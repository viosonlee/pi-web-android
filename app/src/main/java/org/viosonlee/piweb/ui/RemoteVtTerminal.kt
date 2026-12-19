package org.viosonlee.piweb.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.termux.terminal.RemoteTerminalClient
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import org.viosonlee.piweb.api.TerminalGeometry
import org.viosonlee.piweb.api.TerminalOutputFrame

/** Main-thread remote VT state only. There is no local process, PTY, or clipboard event handler. */
internal class RemoteVtTerminal(initial: TerminalGeometry, private val reply: (String) -> Unit) {
    private var geometry = initial
    private var processingReplay = false
    private var repliesAllowed = false
    private val unicode = TerminalUnicodeChunks()
    private var pasteCapture: StringBuilder? = null
    val acceptsLocalInput: Boolean get() = !processingReplay
    private val client = object : RemoteTerminalClient {}
    private val output = object : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {
            val capture = pasteCapture
            if (capture != null) capture.append(data.decodeToString(offset, offset + count))
            else if (repliesAllowed) reply(data.decodeToString(offset, offset + count))
        }
        override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
        override fun onCopyTextToClipboard(text: String?) = Unit
        override fun onPasteTextFromClipboard() = Unit
        override fun onBell() = Unit
        override fun onColorsChanged() = Unit
    }

    var emulator = create()
        private set
    var displayRevision by mutableIntStateOf(0)
        private set
    var topRow = 0
        private set

    fun reset() {
        processingReplay = false
        repliesAllowed = false
        topRow = 0
        unicode.reset()
        emulator = create()
        displayRevision++
    }

    fun resize(size: TerminalGeometry) {
        if (geometry == size || size.cols < 2 || size.rows < 2) return
        geometry = size
        emulator.resize(size.cols, size.rows)
        clampScroll()
        displayRevision++
    }

    fun append(frame: TerminalOutputFrame, connected: Boolean) {
        val previous = emulator.isAlternateBufferActive
        if (frame is TerminalOutputFrame.Replay) processingReplay = true
        repliesAllowed = connected && !processingReplay
        try {
            val replay = frame is TerminalOutputFrame.Replay
            val bytes = unicode.decode(frame.data, replay, frame is TerminalOutputFrame.Replay && frame.complete)
                .encodeToByteArray()
            emulator.append(bytes, bytes.size)
        } finally {
            if (frame is TerminalOutputFrame.Replay && frame.complete) processingReplay = false
            repliesAllowed = false
        }
        if (previous != emulator.isAlternateBufferActive || emulator.isAlternateBufferActive) topRow = 0
        else if (topRow < 0) topRow -= emulator.scrollCounter.coerceAtLeast(0)
        emulator.clearScrollCounter()
        clampScroll()
        displayRevision++
    }

    fun scrollOlder(rows: Int) {
        val before = topRow
        topRow -= rows
        clampScroll()
        if (topRow != before) displayRevision++
    }

    /** Local-only explicit paste; capture the emulator's protocol formatting without emitting a reply. */
    fun pasteSequence(text: String): String {
        val capture = StringBuilder()
        pasteCapture = capture
        return try {
            emulator.paste(text)
            capture.toString()
        } finally {
            pasteCapture = null
        }
    }

    fun keySequence(normal: String): String =
        if (emulator.isCursorKeysApplicationMode && normal in CURSOR_KEYS) "\u001bO" + normal.last()
        else normal

    fun visibleText(): String = emulator.screen
        .getSelectedText(0, topRow, geometry.cols, topRow + geometry.rows - 1, false).trimEnd()

    fun copySnapshot(): TerminalCopySnapshot {
        val screen = emulator.screen
        return terminalCopySnapshot(-screen.activeTranscriptRows, geometry.rows - 1, emulator.cursorRow, topRow,
            textAt = { row -> screen.getSelectedText(0, row, geometry.cols - 1, row, false, false) },
            wrapsToNext = screen::getLineWrap,
        )
    }

    fun copyText(): String = copySnapshot().text

    private fun clampScroll() { topRow = topRow.coerceIn(-emulator.screen.activeTranscriptRows, 0) }

    private fun create() = TerminalEmulator(output, geometry.cols, geometry.rows, 2000, client)

    private companion object {
        val CURSOR_KEYS = setOf("\u001b[A", "\u001b[B", "\u001b[C", "\u001b[D")
    }
}
