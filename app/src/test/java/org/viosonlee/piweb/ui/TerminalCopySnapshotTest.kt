package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalCopySnapshotTest {
    @Test fun joinsWrappedRowsAndKeepsInteriorWhitespaceAndCursorRows() {
        val physical = listOf("a  中", "文e\u0301", "next", "", "", "")
        val snapshot = terminalCopySnapshot(-2, 3, cursorRow = 2, topRow = -1,
            textAt = { physical[it + 2] }, wrapsToNext = { it == -2 })
        assertEquals("a  中文e\u0301\nnext\n\n", snapshot.text)
        assertEquals(0, snapshot.viewportLine)
    }

    @Test fun mapsScrolledPhysicalRowsToLogicalLinesWithoutViewportPadding() {
        val physical = listOf("old", "wrap-", "continued", "bottom", "", "")
        val snapshot = terminalCopySnapshot(-3, 2, cursorRow = 0, topRow = -1,
            textAt = { physical[it + 3] }, wrapsToNext = { it == -2 })
        assertEquals("old\nwrap-continued\nbottom", snapshot.text)
        assertEquals(1, snapshot.viewportLine)
    }

    @Test fun joinsSplitEmojiAndKeepsMalformedAndReplayBoundariesSeparate() {
        val chunks = TerminalUnicodeChunks()
        assertEquals("中", chunks.decode("中\ud83d", false, false))
        assertEquals("", chunks.decode("", false, false))
        assertEquals("😀e\u0301", chunks.decode("\ude00e\u0301", false, false))
        assertEquals("�", chunks.decode("\ud83d", true, true))
        assertEquals("�", chunks.decode("\ude00", false, false))
        assertEquals("", chunks.decode("\ud83d", false, false))
        chunks.reset()
        assertEquals("�", chunks.decode("\ude00", false, false))
    }
}
