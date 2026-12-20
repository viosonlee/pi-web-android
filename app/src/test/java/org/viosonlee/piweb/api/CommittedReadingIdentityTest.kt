package org.viosonlee.piweb.api

import org.junit.Assert.*
import org.junit.Test

class CommittedReadingIdentityTest {
    private fun page(vararg entries: TranscriptHistoryEntry) = TranscriptHistoryPage(0, entries.size, entries.toList())

    @Test fun requiresAnActualOwnedCommittedRow() {
        val row = ChatMessage("assistant", emptyList(), entryId = "e1")
        val entry = TranscriptHistoryEntry("""{"role":"assistant","entryId":"e1"}""", row)
        assertEquals(CommittedReadingIdentity("assistant", "e1"), page(entry).committedReadingIdentity(row))
        assertNull(page(entry).committedReadingIdentity(row.copy()))
        assertNull(page(entry, entry).committedReadingIdentity(row))
    }

    @Test fun numericIdsAndMismatchedOrInvalidWireFailClosed() {
        val row = ChatMessage("assistant", emptyList(), entryId = "123")
        for (wire in listOf(
            """{"role":"assistant","entryId":123}""",
            """{"role":"user","entryId":"123"}""",
            """{"role":"assistant","entryId":"other"}""",
            "{",
            null,
        )) {
            assertNull(page(TranscriptHistoryEntry(wire, row)).committedReadingIdentity(row))
        }
    }

    @Test fun unknownAndGeneratedRowsDoNotBecomePersistentAnchors() {
        val row = ChatMessage("custom", emptyList(), entryId = "event")
        val entry = TranscriptHistoryEntry("""{"role":"custom","entryId":"event"}""", row)
        assertNull(page(entry).committedReadingIdentity(row))
        assertNull(page().committedReadingIdentity(ChatMessage("assistant", emptyList(), streamId = "live")))
    }
}
