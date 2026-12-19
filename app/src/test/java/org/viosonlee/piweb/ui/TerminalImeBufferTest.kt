package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test

class TerminalImeBufferTest {
    @Test fun japaneseCompositionIsLocalAndCommitReplacesItOnce() {
        val sent = mutableListOf<String>()
        val input = TerminalImeBuffer { sent.add(it) }
        input.compose("ni", 1)
        input.compose("nihon", 1)
        assertTrue(sent.isEmpty())
        assertTrue(input.commit("日本"))
        assertTrue(input.finish())
        assertEquals(listOf("日本"), sent)
        input.compose("かな", 1)
        assertTrue(input.finish(enter = true))
        assertTrue(input.finish())
        assertEquals(listOf("日本", "かな\r"), sent)
    }

    @Test fun deletesLocalSupplementaryCharactersAndOnlyThenUsesRemoteDeleteSequences() {
        val sent = mutableListOf<String>()
        val input = TerminalImeBuffer { sent.add(it) }
        input.compose("😀a", 1)
        assertTrue(input.delete(1, 0, inCodePoints = true))
        assertEquals("😀", input.pending)
        assertTrue(input.delete(1, 0, inCodePoints = false))
        assertEquals("", input.pending)
        assertTrue(sent.isEmpty())
        assertTrue(input.delete(3, 1, inCodePoints = true))
        assertEquals(listOf("\u007f\u007f\u007f\u001b[3~"), sent)
    }

    @Test fun cancelAndFailedTransportDoNotReplayCompositionIntoAnotherScope() {
        val sent = mutableListOf<String>()
        val old = TerminalImeBuffer { sent.add(it) }
        old.compose("まだ", 1)
        old.cancel()
        assertFalse(old.finish())
        assertFalse(old.commit("stale"))
        val rejected = TerminalImeBuffer { false }
        rejected.compose("失敗", 1)
        assertFalse(rejected.finish())
        assertTrue(rejected.finish()) // An empty retry sends nothing.
        val next = TerminalImeBuffer { sent.add(it) }
        assertTrue(next.commit("新しい\r\n行\n"))
        assertEquals(listOf("新しい\r行\r"), sent)
    }

    @Test fun printableControlsAndMetaUseTerminalBytes() {
        assertEquals("\u0003", terminalPrintableKey('c'.code, control = true, alt = false))
        assertEquals("\u001b\u001b", terminalPrintableKey('['.code, control = true, alt = true))
        assertEquals("\u001b文", terminalPrintableKey('文'.code, control = false, alt = true))
        assertNull(terminalPrintableKey('文'.code, control = true, alt = false))
    }
}
