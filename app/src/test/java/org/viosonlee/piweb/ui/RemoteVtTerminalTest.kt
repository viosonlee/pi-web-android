package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.TerminalGeometry
import org.viosonlee.piweb.api.TerminalOutputFrame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RemoteVtTerminalTest {
    @Test fun cursorPositionUpdatesExistingCellsAcrossSplitWrites() {
        val terminal = RemoteVtTerminal(TerminalGeometry(20, 4)) { error("unexpected reply") }
        terminal.live("abcd\r\nsecond")
        terminal.live("\u001b[")
        terminal.live("1;3HXY")
        assertEquals("abXY\nsecond", terminal.visibleText())
        terminal.live("\u001b[1;2H\u001b[K")
        assertEquals("a\nsecond", terminal.visibleText())
        terminal.resize(TerminalGeometry(1, 1))
        assertEquals(4, terminal.emulator.mRows)
    }

    @Test fun alternateScreenRestoresNormalCursorAndScrollbackWithoutLeakingItsText() {
        val terminal = RemoteVtTerminal(TerminalGeometry(20, 3)) {}
        terminal.live("old\r\nnormal-1\r\nnormal-2\r\nnormal-3")
        val normal = terminal.visibleText()
        val copy = terminal.copyText()
        val cursor = terminal.emulator.cursorRow to terminal.emulator.cursorCol
        assertTrue(copy.startsWith("old"))
        terminal.scrollOlder(1)
        assertTrue(terminal.visibleText().startsWith("old"))
        terminal.live("\u001b[?1049h")
        terminal.live("\u001b[Halternate\r\na\r\nb\r\nc")
        assertTrue(terminal.emulator.isAlternateBufferActive)
        assertEquals(0, terminal.emulator.screen.activeTranscriptRows)
        terminal.live("\u001b[?1049l")
        assertFalse(terminal.emulator.isAlternateBufferActive)
        assertEquals(normal, terminal.visibleText())
        assertEquals(copy, terminal.copyText())
        assertEquals(cursor, terminal.emulator.cursorRow to terminal.emulator.cursorCol)
    }

    @Test fun onlyLiveRendererQueriesMayReplyAndResetDoesNotCarryReplayStateAcrossConnections() {
        val replies = mutableListOf<String>()
        val terminal = RemoteVtTerminal(TerminalGeometry(20, 4)) { replies += it }
        terminal.append(TerminalOutputFrame.Replay("中文\u001b[", complete = false), connected = true)
        terminal.append(TerminalOutputFrame.Replay("6n", complete = true), connected = true)
        assertEquals("中文", terminal.visibleText())
        assertEquals(emptyList<String>(), replies)
        terminal.live("\u001b[6n")
        assertEquals(listOf("\u001b[1;5R"), replies)
        terminal.append(TerminalOutputFrame.Replay("\u001b[6n", complete = false), connected = true)
        terminal.reset()
        terminal.live("\u001b[6n")
        assertEquals(listOf("\u001b[1;5R", "\u001b[1;1R"), replies)
    }

    @Test fun arrowButtonsHonorRemoteCursorApplicationMode() {
        val terminal = RemoteVtTerminal(TerminalGeometry(20, 4)) {}
        assertEquals("\u001b[A", terminal.keySequence("\u001b[A"))
        terminal.live("\u001b[?1h")
        assertEquals("\u001bOA", terminal.keySequence("\u001b[A"))
        assertEquals("\u001bOD", terminal.keySequence("\u001b[D"))
        assertEquals("\t", terminal.keySequence("\t"))
        terminal.live("\u001b[?1l")
        assertEquals("\u001b[A", terminal.keySequence("\u001b[A"))
    }

    @Test fun canvasBufferPreservesWideAndCombiningTextAcrossOutputFrames() {
        val terminal = RemoteVtTerminal(TerminalGeometry(20, 3)) {}
        terminal.live("中\ud83d")
        terminal.live("\ude00e")
        terminal.live("\u0301  tail")
        assertEquals("中😀e\u0301  tail", terminal.visibleText())
        assertEquals("中😀e\u0301  tail", terminal.copyText())
    }

    @Test fun firstOutputSurvivesTheFirstRealViewportResizeInBothOrders() {
        val measured = TerminalGeometry(42, 18)
        val beforeResize = RemoteVtTerminal(TerminalGeometry.Unmeasured) {}
        val afterResize = RemoteVtTerminal(TerminalGeometry.Unmeasured) {}
        beforeResize.live("origin-output")
        beforeResize.resize(measured)
        afterResize.resize(measured)
        afterResize.live("origin-output")
        assertEquals("origin-output", beforeResize.visibleText())
        assertEquals(beforeResize.visibleText(), afterResize.visibleText())
    }

    private fun RemoteVtTerminal.live(text: String) = append(TerminalOutputFrame.Live(text), connected = true)
}
