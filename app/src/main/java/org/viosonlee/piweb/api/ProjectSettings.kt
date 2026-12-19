package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject

internal enum class FolderSource(val wire: String, val label: String) {
    PROJECT("project", "项目设置"), MACHINE("machine", "机器默认设置"),
    DEPLOYMENT("deployment", "部署设置"), ENVIRONMENT("environment", "环境变量锁定"),
    SUGGESTED("suggested", "服务器建议"),
}

internal data class ProjectSettings(
    val project: Project,
    val overrideFolder: String?,
    val effectiveFolder: String,
    val source: FolderSource,
    val enforcedBy: String?,
) {
    val locked get() = source == FolderSource.ENVIRONMENT

    fun patch(name: String, folder: String): JSONObject? {
        val newName = name.trim()
        val newFolder = folder.trim()
        val nameChanged = newName != project.name
        val folderChanged = !locked && newFolder != overrideFolder.orEmpty()
        if (!nameChanged && !folderChanged) return null
        val set = JSONObject()
        if (nameChanged) set.put("name", newName)
        if (folderChanged && newFolder.isNotEmpty()) set.put("worktreeFolder", newFolder)
        return JSONObject().apply {
            if (set.length() > 0) put("set", set)
            if (folderChanged && newFolder.isEmpty()) put("unset", JSONArray().put("/worktreeFolder"))
        }
    }
}

private fun JSONObject.project(expectedId: String): Project {
    val id = getString("id")
    require(id == expectedId) { "服务器返回了其他项目的设置" }
    return Project(id, getString("name"), getString("path"))
}

internal suspend fun PiWebClient.projectSettings(projectId: String): ProjectSettings {
    val response = JSONObject(rawRequest("GET", "${machineProjectPath(defaultMachineId, projectId)}/settings"))
    val project = response.getJSONObject("project")
    val folder = response.getJSONObject("worktreeFolder")
    val source = FolderSource.entries.firstOrNull { it.wire == folder.getString("source") }
        ?: throw PiWebException("无法识别工作树目录的设置来源")
    return ProjectSettings(
        project.project(projectId),
        (project.opt("worktreeFolder") as? String)?.takeIf(String::isNotBlank),
        folder.getString("path").also { require(it.isNotBlank()) },
        source,
        (folder.opt("enforcedBy") as? String)?.takeIf(String::isNotBlank),
    )
}

internal suspend fun PiWebClient.saveProjectSettings(projectId: String, patch: JSONObject): Project =
    JSONObject(rawRequest("PATCH", machineProjectPath(defaultMachineId, projectId), patch)).project(projectId)
