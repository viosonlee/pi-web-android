package org.viosonlee.piweb.api

import org.json.JSONObject

internal data class WorktreePrep(
    val workspacePath: String,
    val manualRefs: List<String>?,
    val branches: List<String> = emptyList(),
)
internal data class WorktreeCreated(val path: String, val warning: String?)

/** Workflows のプロジェクトスコープ。Git コマンドをクライアント側で組み立てない。 */
internal class WorktreeFlows(private val client: PiWebClient, private val projectId: String) {
    private var revision: String? = null

    suspend fun prepare(): WorktreePrep {
        val machine = client.defaultMachineId
        val root = if (machine == LOCAL_MACHINE_ID) "" else "${machineApiPath(machine)}/"
        val plugins = JSONObject(client.rawRequest("GET", "${root}pi-web-plugins/manifest.json"))
            .getJSONArray("plugins")
        revision = (0 until plugins.length()).mapNotNull(plugins::optJSONObject)
            .singleOrNull { it.optString("id") == "workflows" && it.optInt("pairedRequestVersion") == 1 }
            ?.optString("backendRevision")?.takeIf(String::isNotBlank)
            ?: throw PiWebException("当前机器未启用带后端的 Workflows 插件")
        val result = request("prepare", JSONObject.NULL)
        val manual = result.optJSONObject("manual")?.optJSONArray("startingRefs")
        return WorktreePrep(result.getString("workspacePath"), manual?.let { refs ->
            List(refs.length(), refs::getString)
        }, result.optJSONArray("branches")?.let { branches ->
            List(branches.length(), branches::getString)
        }.orEmpty())
    }

    suspend fun dispatch(base: String, purpose: String, configuredParent: String?): Pair<String, String> {
        require(base.isNotBlank() && purpose.isNotBlank() && purpose.length <= 8000)
        val input = JSONObject().put("base", base.trim()).put("description", purpose.trim())
        configuredParent?.let { input.put("worktreeParent", it) }
        val result = request("dispatch", input)
        val workspace = requireNotNull(result.opt("workspaceId") as? String)
        val session = requireNotNull(result.opt("sessionId") as? String)
        machineWorkspacePath(client.defaultMachineId, projectId, workspace)
        machineSessionPath(client.defaultMachineId, session)
        return workspace to session
    }

    suspend fun create(destination: String, branch: String, base: String): WorktreeCreated {
        val location = destination.trim()
        val name = branch.trim()
        val ref = base.trim()
        validateManualWorktreeCreation(location, name, ref)
        val result = request("create-worktree", JSONObject()
            .put("destination", location).put("branch", name).put("base", ref))
        return WorktreeCreated(requireNotNull(result.opt("path") as? String).also { require(isWorktreeDestination(it)) },
            (result.opt("warning") as? String)?.takeIf(String::isNotBlank))
    }

    private suspend fun request(operation: String, input: Any): JSONObject {
        val machine = client.defaultMachineId
        val prefix = if (machine == LOCAL_MACHINE_ID) "api" else machineApiPath(machine)
        val scoped = machineProjectPath(machine, projectId).substringAfterLast('/')
        val body = JSONObject().put("scope", "project").put("projectId", projectId)
            .put("revision", checkNotNull(revision) { "请先加载项目的 Workflows 能力" })
            .put("input", input)
        return JSONObject(client.rawRequest("POST", "$prefix/paired-plugin-backends/workflows/projects/$scoped/$operation", jsonBody = body, oneShot = operation != "prepare"))
    }
}

internal fun validateManualWorktreeCreation(destination: String, branch: String, base: String) {
    val name = branch.trim()
    val ref = base.trim()
    require(isWorktreeDestination(destination.trim())) { "请输入服务器上的绝对路径，末尾须是目录名" }
    require(name.isNotEmpty() && !name.startsWith("-") && name != "HEAD" &&
        name.toByteArray().size <= 1024) { "请输入有效的新分支名" }
    require(ref.isNotEmpty() && ref.toByteArray().size <= 1024) { "请输入有效的起始引用" }
}

private fun isWindowsWorktreePath(path: String): Boolean =
    path.startsWith("\\\\") || (path.length >= 3 && (path[0] in 'A'..'Z' || path[0] in 'a'..'z') &&
        path[1] == ':' && (path[2] == '/' || path[2] == '\\'))

internal fun isWorktreeDestination(path: String): Boolean =
    (path.startsWith("/") || isWindowsWorktreePath(path)) &&
        !path.endsWith("/") && !path.endsWith("\\") && '\u0000' !in path && path.toByteArray().size <= 4096

internal fun worktreeFolderName(input: String): String = input.trim().takeIf {
    it.isNotEmpty() && it.length <= 255 && it != "." && it != ".." &&
        it.none { ch -> ch == '/' || ch == '\\' || ch == '\u0000' }
}.orEmpty()

internal fun worktreeBranchSuggestion(name: String): String {
    if (name.isEmpty()) return ""
    val branch = name.replace(Regex("[^\\p{L}\\p{N}\\p{M}_-]+"), "-").trim('-')
    return when (branch) {
        "HEAD" -> "worktree-HEAD"
        "" -> "worktree"
        else -> branch
    }
}

internal fun worktreeDestinationSuggestion(parent: String, name: String): String {
    val windows = isWindowsWorktreePath(parent)
    if (!windows && !parent.startsWith("/")) return ""
    val child = worktreeFolderName(name).takeIf(String::isNotEmpty) ?: return ""
    val separator = when {
        parent.endsWith("/") || (windows && parent.endsWith("\\")) -> ""
        windows -> "\\"
        else -> "/"
    }
    return (parent + separator + child).takeIf(::isWorktreeDestination).orEmpty()
}
