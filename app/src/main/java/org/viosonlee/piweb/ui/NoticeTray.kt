package org.viosonlee.piweb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.viosonlee.piweb.api.*

/** Session-scoped, independent of transcript seq. A late HTTP result cannot undo a live update. */
internal class NoticeTrayState(
    private val client: PiWebClient,
    private val session: SessionInfo,
    private val scope: CoroutineScope,
) {
    var inbox by mutableStateOf<NoticeInbox?>(null)
        private set
    var commands by mutableStateOf(emptyList<SessionNotice>())
        private set
    var expanded by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var clearing by mutableStateOf(false)
        private set
    private var epoch = 0L
    private var localId = 0L

    fun command(text: String, level: String) {
        if (text.isBlank()) return
        commands = listOf(SessionNotice("local-${++localId}", text, level, localId)) + commands.take(19)
        if (level == "error") expanded = true
    }

    fun receive(event: JSONObject) {
        val previous = inbox
        val next = runCatching { previous?.applyDelta(session, event) }.getOrNull()
        if (next == null) {
            refresh()
        } else if (next !== previous) {
            epoch++
            show(next)
        }
    }

    private fun show(next: NoticeInbox) {
        val previous = inbox
        if (next.notices.any { item ->
            item.severity == "error" && (previous?.daemon != next.daemon || previous.notices.none { it.id == item.id })
        }) expanded = true
        inbox = next
        error = null
    }

    fun refresh() = fetch(null, null)

    fun dismiss(item: SessionNotice? = null) {
        if (clearing) return
        if (item == null) commands = emptyList()
        else if (commands.any { it === item }) {
            commands = commands.filterNot { it === item }
            return
        }
        inbox?.let { fetch(it, item?.id) }
    }

    private fun fetch(source: NoticeInbox?, id: String?) {
        val ticket = ++epoch
        if (source != null) clearing = true
        scope.launch {
            try {
                val result = client.sessionNotices(session, source, id)
                if (epoch == ticket) show(result)
                else if (source != null) refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ticket == epoch) error = if (source == null) "会话通知加载失败" else "未能清除通知"
            } finally {
                if (source != null) clearing = false
            }
        }
    }
}

@Composable
internal fun NoticeTray(state: NoticeTrayState, modifier: Modifier = Modifier) {
    val items = state.commands + state.inbox?.notices.orEmpty()
    val discarded = state.inbox?.discarded ?: 0
    val count = items.size + discarded
    if (count == 0 && state.error == null) return
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    LaunchedEffect(items.firstOrNull()?.id, state.expanded) {
        if (state.expanded && items.isNotEmpty()) list.scrollToItem(0)
    }
    ElevatedCard(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = colors.surfaceContainerHigh)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Notifications, null, tint = colors.primary, modifier = Modifier.size(20.dp))
            SingleTitle("会话通知 · $count", Modifier.weight(1f).clickable { state.expanded = !state.expanded }
                .padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall)
            if (count > 0) TextButton(onClick = { state.dismiss() }, enabled = !state.clearing) { Text("清空") }
            IconButton(onClick = { state.expanded = !state.expanded }) {
                if (state.expanded) Icon(Icons.Rounded.KeyboardArrowUp, "折叠通知")
                else Icon(Icons.Rounded.KeyboardArrowDown, "展开通知")
            }
        }
        if (state.expanded) LazyColumn(state = list, modifier = Modifier.heightIn(max = 200.dp)) {
            state.error?.let { message ->
                item { TextButton(onClick = state::refresh) { Text("$message，点此重试") } }
            }
            if (discarded > 0) item { Text("更早的 $discarded 条通知已被服务器移除", Modifier.padding(12.dp)) }
            items(items) { notice ->
                Row(Modifier.fillMaxWidth().padding(start = 14.dp)) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        val (name, color) = when (notice.severity) {
                            "error" -> "错误" to colors.error
                            "warning" -> "警告" to colors.tertiary
                            "success" -> "成功" to colors.primary
                            else -> "提示" to colors.primary
                        }
                        Text(name, color = color, style = MaterialTheme.typography.labelMedium)
                        SelectionContainer { Text(notice.message, style = MaterialTheme.typography.bodyMedium) }
                        if (notice.truncated) Text("服务器已截断此消息", style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(enabled = !state.clearing, onClick = { state.dismiss(notice) }) {
                        Icon(Icons.Rounded.Close, "关闭此通知", Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
