package org.viosonlee.piweb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.viosonlee.piweb.api.SessionTreeSnapshot
import org.viosonlee.piweb.api.SessionTreeTarget

@Composable
internal fun SessionTreeDialog(
    tree: SessionTreeSnapshot,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onApply: (SessionTreeTarget, String?, Boolean) -> Unit,
) {
    var selected by remember(tree) { mutableStateOf<String?>(null) }
    var summarize by remember(tree) { mutableStateOf(false) }
    var instructions by remember(tree) { mutableStateOf("") }
    val rows = remember(tree) { tree.rows() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("会话树") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rows.isEmpty()) Text("还没有可切换的历史。")
                LazyColumn(Modifier.heightIn(max = 215.dp)) {
                    items(rows, key = { it.node.id }) { (node, depth, active) ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = node.id }
                                .padding(start = (depth * 7).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected == node.id, onClick = null, enabled = !busy)
                            Column(Modifier.weight(1f).padding(4.dp)) {
                                Text(node.label?.ifBlank { node.summary } ?: node.summary.ifBlank { node.kind },
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (active) Text(if (tree.activeLeafId == node.id) "当前位置" else "当前分支",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (rows.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(summarize, onCheckedChange = { summarize = it }, enabled = !busy)
                        Text("切换时为离开的分支生成摘要")
                    }
                    if (summarize) OutlinedTextField(
                        value = instructions,
                        onValueChange = { instructions = it.take(10_000) },
                        label = { Text("摘要要求（可选）") },
                        enabled = !busy,
                        maxLines = 2,
                    )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = selected != null && !busy, onClick = {
                selected?.let { onApply(tree.target(it), instructions.takeIf { summarize }, false) }
            }) { Text("切换") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = selected != null && !busy, onClick = {
                    selected?.let { onApply(tree.target(it), null, true) }
                }) { Text("创建分支") }
                TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
