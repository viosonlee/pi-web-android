package org.viosonlee.piweb.api

import java.net.URLEncoder

internal const val LOCAL_MACHINE_ID = "local"

private fun routeSegment(value: String): String {
    require(value.isNotBlank() && value != "." && value != "..") { "Invalid route segment" }
    return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

// マシン ID はすべて接続先ゲートウェイのパスに入れ、URL/資格情報を切り替えない。
internal fun machineApiPath(machineId: String): String = "api/machines/${routeSegment(machineId)}"

internal fun machineSessionPath(machineId: String, sessionId: String): String =
    "${machineApiPath(machineId)}/sessions/${routeSegment(sessionId)}"

internal fun machineProjectPath(machineId: String, projectId: String): String =
    "${machineApiPath(machineId)}/projects/${routeSegment(projectId)}"

internal fun machineWorkspacePath(machineId: String, projectId: String, workspaceId: String): String =
    "${machineProjectPath(machineId, projectId)}/workspaces/${routeSegment(workspaceId)}"

internal fun machineTerminalPath(
    machineId: String,
    pluginId: String,
    projectId: String,
    workspaceId: String,
): String {
    val prefix = if (machineId == LOCAL_MACHINE_ID) "api" else machineApiPath(machineId)
    return "$prefix/paired-plugin-backends/${routeSegment(pluginId)}/projects/" +
        "${routeSegment(projectId)}/workspaces/${routeSegment(workspaceId)}"
}
