package org.viosonlee.piweb.api

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal enum class GitState { UNMODIFIED, MODIFIED, ADDED, DELETED, RENAMED, COPIED, UNTRACKED, IGNORED, CONFLICTED }

internal data class WorkspaceGitFile(
    val path: String,
    val oldPath: String?,
    val index: GitState,
    val workingTree: GitState,
    val submoduleFrom: String?,
    val submoduleTo: String?,
)

internal data class WorkspaceGitStatus(
    val isRepository: Boolean,
    val branch: String?,
    val upstream: String?,
    val ahead: Int?,
    val behind: Int?,
    val files: List<WorkspaceGitFile>,
    val submodules: List<String>,
)

internal data class WorkspaceGitDiff(val text: String, val truncated: Boolean)

/** Only the two read-only operations exported by the upstream Git workspace plugin. */
internal class WorkspaceGitApi(
    private val client: PiWebClient,
    private val projectId: String,
    private val workspaceId: String,
) {
    private val machineId = client.defaultMachineId
    private val prefix = if (machineId == LOCAL_MACHINE_ID) "" else "${machineApiPath(machineId)}/"
    private val route = machineTerminalPath(machineId, "git", projectId, workspaceId)

    suspend fun status(): WorkspaceGitStatus {
        val document = request("status", JSONObject.NULL)
        val files = document.getJSONArray("files")
        val submodules = document.optJSONArray("submodules")
        return WorkspaceGitStatus(
            document.strictBoolean("isGitRepo"), document.optionalText("branch"),
            document.optionalText("upstream"), document.optionalCounter("ahead"),
            document.optionalCounter("behind"), List(files.length()) { index ->
                val item = files.getJSONObject(index)
                WorkspaceGitFile(
                    item.strictText("path"), item.optionalText("oldPath"), gitState(item.strictText("index")),
                    gitState(item.strictText("workingTree")), item.optionalText("submoduleFromCommit"),
                    item.optionalText("submoduleToCommit"),
                )
            },
            submodules?.let { List(it.length()) { index ->
                it.get(index) as? String ?: throw PiWebException("Git 子模块列表格式不正确")
            } } ?: emptyList(),
        )
    }

    suspend fun diff(file: WorkspaceGitFile, staged: Boolean): WorkspaceGitDiff {
        val input = JSONObject().put("path", file.path).put("staged", staged)
        val document = request("diff", input)
        val normalized = file.path.split('/', '\\').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        if (document.strictBoolean("staged") != staged || document.optionalText("path") != normalized) {
            throw PiWebException("服务器返回的 Git 差异与所选文件或暂存状态不一致")
        }
        return WorkspaceGitDiff(document.strictText("diff"), document.strictBoolean("truncated"))
    }

    private suspend fun request(operation: String, input: Any): JSONObject {
        // Resolve again on explicit refresh so a restarted/updated plugin cannot pin an old revision.
        val manifest = requestJson(client.newScopedReadCall("${prefix}pi-web-plugins/manifest.json", "GET"))
        val plugins = manifest.getJSONArray("plugins")
        val revision = (0 until plugins.length()).mapNotNull(plugins::optJSONObject)
            .singleOrNull { it.opt("id") == "git" && it.optInt("pairedRequestVersion") == 1 }
            ?.optionalText("backendRevision")?.takeIf(String::isNotBlank)
            ?: throw PiWebException("所选机器未启用支持后端请求的 Git 插件")
        val body = JSONObject().put("revision", revision).put("input", input)
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        currentCoroutineContext().ensureActive()
        return requestJson(client.newScopedReadCall("$route/$operation", "POST", body))
    }

    private suspend fun requestJson(call: Call): JSONObject = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(PiWebException("连接 Git 后端失败"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw PiWebException("Git 请求失败（HTTP ${it.code}）")
                        val data = it.peekBody(MAX_RESPONSE + 1).bytes()
                        if (data.size > MAX_RESPONSE) throw PiWebException("Git 响应过大，请在原版 Web 面板中查看")
                        JSONObject(data.decodeToString())
                    }
                }
                if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
            }
        })
    }

    private companion object { const val MAX_RESPONSE = 4L * 1024 * 1024 }
}

private fun JSONObject.strictText(key: String): String =
    opt(key) as? String ?: throw PiWebException("Git 响应字段格式不正确：$key")

private fun JSONObject.optionalText(key: String): String? = if (has(key)) strictText(key) else null

private fun JSONObject.strictBoolean(key: String): Boolean =
    opt(key) as? Boolean ?: throw PiWebException("Git 响应字段格式不正确：$key")

private fun JSONObject.optionalCounter(key: String): Int? = if (has(key)) {
    (opt(key) as? Int)?.takeIf { it >= 0 } ?: throw PiWebException("Git 分支计数字段格式不正确：$key")
} else null

private fun gitState(word: String): GitState =
    GitState.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
        ?: throw PiWebException("Git 文件状态未知")
