package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.*

@Composable
internal fun QueueBar(
    client: PiWebClient, session: SessionInfo, status: SessionStatus, follow: Boolean, onFollow: (Boolean) -> Unit,
    onStatus: (SessionStatus) -> Unit, onRecall: (String) -> Unit, onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var show by remember { mutableStateOf(false) }
    var confirm by remember(status.queue) { mutableStateOf<Int?>(null) }
    var pending by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(status)
    fun send(action: String, index: Int = -1, dismiss: String? = null) {
        if (pending) return
        pending = true
        scope.launch {
            try {
                val result = client.sessionAction(session, action, status.queue, index, dismiss)
                if (latest == status) onStatus(result)
                if (action == "edit") {
                    onRecall(status.queue[index].text)
                    show = false
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                show = false
                onError("操作未确认，请核对会话最新状态后再试")
            } finally { pending = false }
        }
    }
    if (status.warnings.isNotEmpty()) Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
        status.warnings.forEach { warning ->
            Row(Modifier.padding(horizontal = 12.dp)) {
                Text(warning.message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                warning.dismiss?.let { id ->
                    TextButton(enabled = !pending, onClick = { send("dismiss",dismiss=id) }) { Text("忽略") }
                }
            }
        }
    }
    if (status.isStreaming || status.queue.isNotEmpty()) Row {
        if (status.isStreaming) TextButton(onClick = { onFollow(!follow) }) {
            Text(if (follow) "发送方式 · 排队" else "发送方式 · 插话")
        }
        if (status.queue.isNotEmpty()) TextButton(onClick = { show = true }) { Text("队列 (${status.queue.size})") }
    }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text("消息队列") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (status.queue.isEmpty()) Text("队列为空")
            status.queue.forEachIndexed { i, row ->
                Text(if (row.kind == "steer") "插话" else "排队", style = MaterialTheme.typography.labelMedium)
                Text(row.text)
                if (row.hasAttachments || row.attachmentCount > 0) Text("包含附件")
                Row {
                    TextButton(enabled = !pending, onClick = { send("toggle", i) }) { Text("切换") }
                    TextButton(enabled = !pending, onClick = { confirm = i }) { Text("取回") }
                    TextButton(enabled = !pending, onClick = { send("remove", i) }) { Text("移除") }
                }
            }
            confirm?.let { i ->
                Text(if (i < 0) "清空全部待发消息？" else "将文字放回输入框。附件无法取回，后续消息可能先发出。")
                TextButton(onClick = { confirm = null; send(if (i < 0) "clear" else "edit", i) }) { Text("确认") }
                TextButton(onClick = { confirm = null }) { Text("取消") }
            }
        }
    }, confirmButton = { TextButton(onClick = { show = false }) { Text("关闭") } },
        dismissButton = { TextButton(enabled = !pending && status.queue.isNotEmpty(), onClick = { confirm = -1 }) { Text("清空队列") } })
}
