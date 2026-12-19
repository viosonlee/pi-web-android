package org.viosonlee.piweb.ui

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.TextStyle
import com.termux.view.TerminalRenderer

@Composable
internal fun rememberRemoteVtRenderer(): TerminalRenderer {
    val renderSize = with(LocalDensity.current) { 12.sp.roundToPx() }.coerceAtLeast(1)
    return remember(renderSize) { TerminalRenderer(renderSize, Typeface.MONOSPACE) }
}

@Composable
internal fun RemoteVtViewport(
    terminal: RemoteVtTerminal,
    renderer: TerminalRenderer,
    modifier: Modifier = Modifier,
) {
    val padding = with(LocalDensity.current) { 4.dp.toPx() }
    val revision = terminal.displayRevision
    val visible = remember(terminal, revision) { terminal.visibleText() }
    val drag = remember(terminal, renderer) { floatArrayOf(0f) }
    val lineHeight = renderer.fontLineSpacing.coerceAtLeast(1)
    Canvas(modifier.semantics {
        text = AnnotatedString(visible.ifBlank { "（暂无输出）" })
    }.draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { delta ->
            drag[0] += delta
            val rows = (drag[0] / lineHeight).toInt()
            if (rows != 0) {
                drag[0] -= rows * lineHeight
                terminal.scrollOlder(rows)
            }
        },
        onDragStopped = { drag[0] = 0f },
    )) {
        // Observe VT updates in the draw phase, with all engine mutation on the main thread.
        @Suppress("UNUSED_VARIABLE")
        val frame = terminal.displayRevision
        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            val save = canvas.save()
            canvas.clipRect(0f, 0f, size.width, size.height)
            canvas.drawColor(terminal.emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND])
            canvas.translate(padding, padding)
            renderer.render(terminal.emulator, canvas, terminal.topRow, -1, -2, -1, -1)
            canvas.restoreToCount(save)
        }
    }
}
