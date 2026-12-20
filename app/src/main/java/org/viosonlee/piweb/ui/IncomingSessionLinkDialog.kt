package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.*

/** User-submitted links never alter connection settings or supply a destination for authentication. */
@Composable
internal fun IncomingSessionLinkDialog(
    gateway: PiWebClient,
    approvedBase: String,
    configuredRemotes: List<String>,
    onOpen: (String, ResolvedScheduledConversation) -> Unit,
    onClose: () -> Unit,
) {
    var input by remember(gateway, approvedBase) { mutableStateOf("") }
    var error by remember(gateway, approvedBase) { mutableStateOf<String?>(null) }
    var busy by remember(gateway, approvedBase) { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val latestOpen by rememberUpdatedState(onOpen)
    AlertDialog(
        onDismissRequest = onClose,
        title = { SingleTitle("打开会话链接") },
        text = {
            Column {
                Text("仅打开当前已连接服务器的会话链接，不会切换服务器。")
                OutlinedTextField(
                    input, { next -> input = next.take(8193); error = null },
                    label = { Text("会话链接") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    enabled = !busy,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) Text("正在核对会话位置…")
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
        confirmButton = {
            Button(enabled = !busy && input.isNotBlank(), onClick = {
                if (busy) return@Button
                val link = incomingSessionLink(approvedBase, input)
                if (link == null) {
                    error = "链接无效，或不属于当前服务器。"
                    return@Button
                }
                val remotes = configuredRemotes.toList()
                busy = true
                error = null
                coroutine.launch {
                    try {
                        val result = discoverIncomingSession(link, remotes, { machine, session ->
                            gateway.forMachine(machine).locateIncomingSession(session)
                        })
                        when (result) {
                            is IncomingSessionDiscovery.Found -> {
                                val location = result.target
                                val ref = ScheduledConversationRef(result.machine, location.project, location.workspace, location.session)
                                val verified = gateway.forMachine(result.machine).resolveScopedConversation(ref, expectedCwd = null)
                                ensureActive()
                                if (verified == null) error = "找不到会话对应的项目或工作区。"
                                else latestOpen(result.machine, verified)
                            }
                            is IncomingSessionDiscovery.NotFound -> {
                                error = if (result.unchecked.isEmpty()) "未找到该会话。"
                                else "未找到该会话，部分机器暂无法核对。"
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = "无法打开会话，请检查服务器连接后重试。"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("打开") }
        },
    )
}
