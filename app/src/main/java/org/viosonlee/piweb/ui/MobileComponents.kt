package org.viosonlee.piweb.ui

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SingleTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = LocalContentColor.current,
    scroll: Boolean = true,
) {
    val line = remember(text) { text.replace(Regex("[\\r\\n\\u2028\\u2029]+"), " ").trim() }
    Text(
        line, modifier.then(if (scroll) Modifier.basicMarquee(iterations = 3) else Modifier),
        maxLines = 1, softWrap = false, overflow = if (scroll) TextOverflow.Clip else TextOverflow.Ellipsis,
        color = color, style = style,
    )
}

@Composable
internal fun MobileHeader(
    title: String,
    subtitle: String = "",
    back: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) IconButton(onClick = back) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
        } else Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            SingleTitle(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle.isNotBlank()) SingleTitle(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, scroll = false,
            )
        }
        actions()
    }
}

@Composable
internal fun ReloadButton(enabled: Boolean = true, reload: () -> Unit) {
    IconButton(enabled = enabled, onClick = reload) { Icon(Icons.Rounded.Refresh, "刷新") }
}

@Composable
internal fun MoreActions(
    label: String,
    enabled: Boolean = true,
    onOpen: () -> Unit = {},
    items: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(enabled = enabled, onClick = { onOpen(); open = true }) {
            Icon(Icons.Rounded.MoreVert, label)
        }
        DropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            items { open = false }
        }
    }
}

@Composable
internal fun MessageComposer(
    draft: String,
    onChange: (String) -> Unit,
    sending: Boolean,
    reading: Boolean,
    hasAttachment: Boolean,
    onAttach: () -> Unit,
    onSend: () -> Unit,
) {
    val clear = Color.Transparent
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = !sending, onClick = onAttach) {
                if (reading) Icon(Icons.Rounded.Close, "取消读取")
                else Icon(Icons.Rounded.Add, "添加附件")
            }
            TextField(
                value = draft, onValueChange = onChange, modifier = Modifier.weight(1f),
                enabled = !sending, placeholder = { Text("输入消息", maxLines = 1) }, maxLines = 4,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = clear, unfocusedIndicatorColor = clear, disabledIndicatorColor = clear,
                    focusedContainerColor = clear, unfocusedContainerColor = clear, disabledContainerColor = clear,
                ),
            )
            FilledIconButton(enabled = (draft.isNotBlank() || hasAttachment) && !sending && !reading, onClick = onSend) {
                Icon(Icons.AutoMirrored.Rounded.Send, "发送")
            }
        }
    }
}
