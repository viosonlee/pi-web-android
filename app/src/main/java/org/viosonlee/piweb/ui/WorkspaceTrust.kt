package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.viosonlee.piweb.api.*

internal data class TrustState(val path: String, val trusted: Boolean, val decision: Boolean?)

internal suspend fun PiWebClient.workspaceTrust(workspace: Workspace, choice: Boolean? = null): TrustState {
    val route = machineWorkspacePath(defaultMachineId, workspace.projectId, workspace.id) + "/trust"
    val raw = if (choice == null) rawRequest("GET", route)
        else rawRequest("PUT", route, JSONObject().put("trusted", choice))
    val result = JSONObject(raw)
    require(result.has("decision") && (result.isNull("decision") || result.opt("decision") is Boolean))
    val path = result.opt("path") as? String
    require(!path.isNullOrBlank() && result.opt("trusted") is Boolean)
    return TrustState(path, result.getBoolean("trusted"), result.opt("decision") as? Boolean)
}

@Composable
internal fun TrustDialog(client: PiWebClient, workspace: Workspace, close: () -> Unit) {
    var current by remember { mutableStateOf<TrustState?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load(change: Boolean? = null) {
        error = null
        busy = true
        try {
            current = client.workspaceTrust(workspace, change)
            if (change != null && current?.trusted != change) error = "服务器未生效，请核对权限"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法确认信任状态，请重新读取"
        } finally { busy = false }
    }
    LaunchedEffect(client, workspace) { load() }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("工作区信任") }, text = {
        Column {
            Text("机器 · ${client.defaultMachineId}")
            Text(current?.path ?: workspace.path)
            current?.let {
                Text(if (it.trusted) "已信任" else "未信任")
                if (it.decision == null) Text("尚未单独设置")
                Text("信任后可能加载此目录的项目配置和扩展。仅信任你了解的代码。")
            }
            if (busy) Text("正在核对…")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        val before = current
        if (!busy && error != null) TextButton(onClick = { scope.launch { load() } }) { Text("重新读取") }
        else if (!busy && before != null) TextButton(enabled = !busy, onClick = {
            if (!busy) scope.launch { load(!before.trusted) }
        }) { Text(if (before.trusted) "撤销信任" else "信任工作区") }
    }, dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("关闭") } })
}
