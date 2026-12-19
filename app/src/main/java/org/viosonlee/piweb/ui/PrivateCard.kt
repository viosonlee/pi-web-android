package org.viosonlee.piweb.ui

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.*

@Composable
internal fun PrivateCard(client: PiWebClient, w: Workspace?, session: SessionInfo, initial: PrivateRecord) {
    if (w == null || initial.sessionId != session.id || session.cwd != w.path || session.archived) {
        Text("此会话无法处理该私密请求")
        return
    }
    key(client, w.id, initial) {
        val scope = rememberCoroutineScope()
        var reply by remember { mutableStateOf<PrivateReply?>(null) }
        var busy by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val current = reply?.record ?: initial
        fun perform(op: String, value: String? = null) {
            if (busy) return
            busy = true
            error = null
            scope.launch {
                try {
                    val next = client.privateInput(w,session,current,op,value)
                    reply = next.copy(delivered = next.delivered || reply?.delivered == true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = "无法确认结果，请先检查状态。不会自动重发。"
                } finally { busy = false }
            }
        }
        LaunchedEffect(Unit) { perform("status") }
        val ready = !busy && error == null && reply?.unavailable == false
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("私密输入 · ${current.purpose}",style = MaterialTheme.typography.titleSmall)
                Text("保存至 ${current.destination}")
                Text(when (current.status) {
                    "waiting" -> "等待输入"
                    "writing" -> "正在写入，请稍后检查"
                    "saved" -> "已保存"
                    "cancelled" -> "已取消"
                    else -> when (current.failure) {
                        "exists" -> "目标已存在"
                        "destination_changed" -> "目标已改变"
                        "write_uncertain" -> "文件可能已保存，请勿重复提交"
                        else -> "写入失败"
                    }
                })
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (reply?.unavailable == true) Text("请求暂不可用，请稍后检查状态")
                if (current.status == "waiting") Row {
                    TextButton(enabled = ready, onClick = { editing = true }) { Text("输入私密值") }
                    TextButton(enabled = ready, onClick = { perform("cancel") }) { Text("取消请求") }
                }
                if (current.finished && reply?.delivered == false) TextButton(
                    enabled = ready && reply?.active == false, onClick = { perform("notify") },
                ) { Text("通知 Agent") }
                TextButton(enabled = !busy, onClick = { perform("status") }) { Text("检查状态") }
            }
        }
        if (editing) {
            // Keep values out of the Compose state registry, drafts and IME learning.
            var field by remember { mutableStateOf<EditText?>(null) }
            var invalid by remember { mutableStateOf(false) }
            DisposableEffect(Unit) { onDispose { field?.text?.clear() } }
            AlertDialog(onDismissRequest = { editing = false },
                properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
                title = { Text("确认私密文件") }, text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("${client.defaultMachineId} · ${w.path}\n${current.purpose}\n${current.destination}")
                        Text("仅在信任此服务器和目标路径时保存。内容将发送至服务器。")
                        AndroidView(factory = { context ->
                            EditText(context).apply {
                                isSaveEnabled = false
                                isSaveFromParentEnabled = false
                                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                                maxLines = 5
                                hint = "私密值"
                                field = this
                            }
                        }, modifier = Modifier.fillMaxWidth())
                        if (invalid) Text("请输入 1 到 65536 字节的内容")
                    }
                }, confirmButton = { TextButton(enabled = ready, onClick = {
                    val value = field?.text?.toString().orEmpty()
                    if (value.isEmpty() || value.toByteArray().size > 65536) invalid = true
                    else {
                        field?.text?.clear()
                        editing = false
                        perform("submit",value)
                    }
                }) { Text("保存文件") } },
                dismissButton = { TextButton(onClick = { editing = false }) { Text("返回") } })
        }
    }
}
