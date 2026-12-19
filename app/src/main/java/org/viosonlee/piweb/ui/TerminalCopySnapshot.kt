package org.viosonlee.piweb.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal data class TerminalCopySnapshot(val text: String, val viewportLine: Int)

internal fun terminalCopySnapshot(
    firstRow: Int,
    lastRow: Int,
    cursorRow: Int,
    topRow: Int,
    textAt: (Int) -> String,
    wrapsToNext: (Int) -> Boolean,
): TerminalCopySnapshot {
    if (firstRow > lastRow) return TerminalCopySnapshot("", 0)
    val physicalLines = (firstRow..lastRow).map(textAt)
    val finalIndex = maxOf(physicalLines.indexOfLast { it.isNotEmpty() },
        (cursorRow - firstRow).coerceIn(0, physicalLines.lastIndex))
    val viewportIndex = (topRow - firstRow).coerceIn(0, finalIndex)
    val logical = StringBuilder()
    var logicalLine = 0
    var offsetLine = 0
    for (index in 0..finalIndex) {
        if (index > 0 && !wrapsToNext(firstRow + index - 1)) {
            logical.append('\n')
            logicalLine++
        }
        if (index == viewportIndex) offsetLine = logicalLine
        logical.append(physicalLines[index])
    }
    return TerminalCopySnapshot(logical.toString(), offsetLine)
}

@Composable
internal fun TerminalCopyView(
    snapshot: TerminalCopySnapshot,
    revision: Int,
    onRefresh: () -> Unit,
    onCopyAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vertical = rememberScrollState()
    var initialY by remember(revision) { mutableFloatStateOf(-1f) }
    val viewportOffset = remember(snapshot) {
        var offset = 0
        repeat(snapshot.viewportLine) {
            val newline = snapshot.text.indexOf('\n', offset)
            if (newline >= 0) offset = newline + 1
        }
        offset.coerceAtMost(snapshot.text.length)
    }
    LaunchedEffect(revision, initialY) {
        if (initialY >= 0f) vertical.scrollTo(initialY.roundToInt())
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onRefresh) { Text("刷新快照") }
            TextButton(onClick = onCopyAll, enabled = snapshot.text.isNotEmpty()) { Text("复制全部") }
            TextButton(onClick = onClose) { Text("完成复制") }
        }
        if (snapshot.text.isEmpty()) {
            Text("（暂无输出）", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        SelectionContainer {
            Text(
                snapshot.text,
                modifier = Modifier.fillMaxSize().verticalScroll(vertical).padding(8.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                softWrap = true,
                onTextLayout = { layout ->
                    if (initialY < 0 && layout.lineCount > 0) {
                        initialY = layout.getLineTop(layout.getLineForOffset(viewportOffset).coerceAtMost(layout.lineCount - 1))
                    }
                },
            )
        }
    }
}
