package org.viosonlee.piweb.api

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume

/** 現在の所有者が削除を許したスナップショット。確認値を画面やログに出さない。 */
class WorkspaceRemovalOffer private constructor(
    val machineId: String,
    val projectId: String,
    val workspaceId: String,
    val path: String,
    val label: String,
    val providerId: String,
    val actionLabel: String,
    val confirmation: String,
    internal val precondition: String,
) {
    internal companion object {
        fun parse(row: JSONObject, machineId: String, projectId: String): WorkspaceRemovalOffer? {
            if (row.opt("projectId") != projectId || row.opt("isMain") != false) return null
            val workspaceId = row.nonBlankString("id") ?: return null
            val path = row.nonBlankString("path") ?: return null
            val provider = row.optJSONObject("provider") ?: return null
            val providerId = provider.nonBlankString("pluginId") ?: return null
            if (provider.optJSONObject("capabilities")?.opt("remove") != true) return null
            val removal = row.optJSONObject("removal") ?: return null
            val precondition = removal.nonBlankString("precondition")?.takeIf { it.length <= 256 } ?: return null
            if (listOf(machineId, projectId, workspaceId).any { it.isBlank() || it == "." || it == ".." }) return null
            val confirmation = removal.nonBlankString("confirmation") ?: return null
            val actionLabel = removal.nonBlankString("actionLabel") ?: return null
            return WorkspaceRemovalOffer(
                machineId, projectId, workspaceId, path, row.nonBlankString("label") ?: workspaceId,
                providerId, actionLabel, confirmation, precondition,
            )
        }
    }
}

internal fun parseWorkspaceRemovalOffer(
    row: JSONObject,
    machineId: String,
    projectId: String,
): WorkspaceRemovalOffer? = WorkspaceRemovalOffer.parse(row, machineId, projectId)

enum class WorkspaceRemovalStatus { QUEUED, RUNNING, SUCCEEDED, FAILED }

internal data class WorkspaceRemovalRun(
    val id: String,
    val status: WorkspaceRemovalStatus,
    internal val machineId: String,
    internal val projectId: String,
    internal val executionWorkspaceId: String,
    internal val terminalId: String,
    internal val targetId: String,
    val targetPath: String,
    val exitCode: Int?,
    internal val executionWorkspacePath: String? = null,
)

internal sealed interface WorkspaceRemovalResult {
    data class Run(val run: WorkspaceRemovalRun) : WorkspaceRemovalResult
    data class NeedsRefresh(val reason: String) : WorkspaceRemovalResult
}

private fun JSONObject.nonBlankString(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)

internal fun parseWorkspaceRemovalRun(json: JSONObject, offer: WorkspaceRemovalOffer): WorkspaceRemovalRun? =
    parseWorkspaceRemovalRun(json, offer.machineId, offer.projectId, offer.workspaceId, offer.path)
        ?.takeIf { it.executionWorkspaceId != offer.workspaceId }

private fun parseWorkspaceRemovalRun(
    json: JSONObject,
    machineId: String,
    projectId: String,
    targetId: String,
    targetPath: String,
): WorkspaceRemovalRun? {
    if (json.opt("projectId") != projectId || json.opt("origin") != "core") return null
    if (json.has("scope") && json.opt("scope") != "workspace") return null
    val metadata = json.optJSONObject("metadata") ?: return null
    if (metadata.opt("pi.operation") != "workspace.delete" ||
        metadata.opt("target.workspaceId") != targetId ||
        metadata.opt("target.workspacePath") != targetPath
    ) return null
    val executionWorkspaceId = json.nonBlankString("workspaceId")
        ?.takeIf { it != "." && it != ".." } ?: return null
    val terminalId = json.nonBlankString("terminalId") ?: return null
    val id = json.nonBlankString("id") ?: return null
    val status = when (json.opt("status")) {
        "queued" -> WorkspaceRemovalStatus.QUEUED
        "running" -> WorkspaceRemovalStatus.RUNNING
        "succeeded" -> WorkspaceRemovalStatus.SUCCEEDED
        "failed" -> WorkspaceRemovalStatus.FAILED
        else -> return null
    }
    return WorkspaceRemovalRun(
        id, status, machineId, projectId, executionWorkspaceId, terminalId, targetId, targetPath,
        json.opt("exitCode") as? Int,
    )
}

internal fun List<Workspace>.verifiedRemovalExecution(projectId: String, workspaceId: String): Workspace? =
    singleOrNull { it.id == workspaceId }?.takeIf { it.canOpenScopedWorkspace(projectId) }

internal suspend fun PiWebClient.hasCurrentRemovalExecution(run: WorkspaceRemovalRun): Boolean {
    if (defaultMachineId != run.machineId || run.executionWorkspacePath.isNullOrBlank()) return false
    return workspaces(run.projectId).verifiedRemovalExecution(run.projectId, run.executionWorkspaceId)
        ?.path == run.executionWorkspacePath
}

/** Queries only the command run bound to the server's deletion receipt. Does not start or retry removal. */
internal suspend fun PiWebClient.readWorkspaceRemovalStatus(expected: WorkspaceRemovalRun): WorkspaceRemovalRun? {
    require(defaultMachineId == expected.machineId)
    val api = TerminalApi(this, expected.projectId, expected.executionWorkspaceId)
    val metadata = JSONObject()
        .put("pi.operation", "workspace.delete")
        .put("target.workspaceId", expected.targetId)
        .put("target.workspacePath", expected.targetPath)
    val runs = api.listRuns(JSONObject().put("terminalId", expected.terminalId).put("metadata", metadata))
    return (0 until runs.length()).mapNotNull { i ->
        val row = runs.optJSONObject(i) ?: return@mapNotNull null
        parseWorkspaceRemovalRun(row, expected.machineId, expected.projectId, expected.targetId, expected.targetPath)
            ?.takeIf { it.id == expected.id && it.terminalId == expected.terminalId &&
                it.executionWorkspaceId == expected.executionWorkspaceId }
            ?.copy(executionWorkspacePath = expected.executionWorkspacePath)
    }.singleOrNull()
}

internal suspend fun PiWebClient.submitWorkspaceRemoval(offer: WorkspaceRemovalOffer): WorkspaceRemovalResult {
    if (defaultMachineId != offer.machineId) return WorkspaceRemovalResult.NeedsRefresh(
        "当前机器已切换。请刷新后重新确认要移除的工作区。",
    )
    val path = machineWorkspacePath(offer.machineId, offer.projectId, offer.workspaceId)
    val bytes = JSONObject().put("precondition", offer.precondition).toString().toByteArray(Charsets.UTF_8)
    if (bytes.size > 4096) return WorkspaceRemovalResult.NeedsRefresh(
        "服务器给出的确认信息无效，请刷新工作区列表。",
    )
    // 破壊的なリクエストをネットワーク再接続で自動再送しない。
    val body = object : RequestBody() {
        override fun contentType() = "application/json; charset=utf-8".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
    }
    val call = newAuthenticatedCall(path, "DELETE", body)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(WorkspaceRemovalResult.NeedsRefresh(
                    "网络中断，无法确认移除任务是否已受理。请先刷新并查看服务端，不要重复提交。",
                ))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    when {
                        it.code == 409 || it.code == 404 -> WorkspaceRemovalResult.NeedsRefresh(
                            "工作区或移除条件已变化。请刷新后核对路径，再重新确认。",
                        )
                        !it.isSuccessful -> WorkspaceRemovalResult.NeedsRefresh(
                            "服务端未确认移除请求（HTTP ${it.code}）。请刷新并检查服务端状态。",
                        )
                        else -> {
                            val run = runCatching {
                                // 正常応答は小さい。確認情報以外は表示しない。
                                val limited = it.peekBody(65_537).bytes()
                                if (limited.size > 65_536) null else
                                    parseWorkspaceRemovalRun(JSONObject(limited.toString(Charsets.UTF_8)), offer)
                            }.getOrNull()
                            if (run == null) WorkspaceRemovalResult.NeedsRefresh(
                                "无法验证移除任务回执。请先刷新并查看服务端，不要重复提交。",
                            ) else WorkspaceRemovalResult.Run(run)
                        }
                    }
                }
                if (continuation.isActive) continuation.resume(result)
            }
        })
    }
}

internal val WorkspaceRemovalRun.pending: Boolean
    get() = status == WorkspaceRemovalStatus.QUEUED || status == WorkspaceRemovalStatus.RUNNING

/** Recover on the execution workspaces. The target may already have disappeared from the list. */
internal suspend fun PiWebClient.removalHistory(
    project: String,
    workspaces: List<Workspace>,
    isCurrent: () -> Boolean = { true },
): List<WorkspaceRemovalRun> {
    val latest = mutableMapOf<String, Pair<String, WorkspaceRemovalRun>>()
    var failures = 0
    val executions = workspaces.groupBy { it.id }.values
        .mapNotNull { it.singleOrNull() }.filter { it.canOpenScopedWorkspace(project) }
    for (workspace in executions) {
        if (!isCurrent()) throw kotlinx.coroutines.CancellationException("Workspace history was superseded")
        val filter = JSONObject().put("metadata", JSONObject().put("pi.operation", "workspace.delete"))
        val rows = try {
            val terminal = TerminalApi(this, project, workspace.id)
            terminal.revision()
            if (!isCurrent()) throw kotlinx.coroutines.CancellationException("Workspace history was superseded")
            terminal.listRuns(filter)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failures++
            continue
        }
        if (!isCurrent()) throw kotlinx.coroutines.CancellationException("Workspace history was superseded")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val metadata = row.optJSONObject("metadata") ?: continue
            val target = metadata.nonBlankString("target.workspaceId") ?: continue
            val path = metadata.nonBlankString("target.workspacePath") ?: continue
            val created = row.nonBlankString("createdAt") ?: continue
            val run = parseWorkspaceRemovalRun(row, defaultMachineId, project, target, path) ?: continue
            if (run.executionWorkspaceId != workspace.id || target == workspace.id) continue
            if (workspaces.any { it.id == target && (!it.canOpenScopedWorkspace(project) || it.path != path || it.isMain) }) continue
            if (created >= latest[target]?.first.orEmpty()) latest[target] = created to run.copy(executionWorkspacePath = workspace.path)
        }
    }
    if (failures > 0 && latest.isEmpty()) throw PiWebException("未能读取全部移除记录，请稍后刷新")
    return latest.values.sortedByDescending { it.first }.map { it.second }
}
