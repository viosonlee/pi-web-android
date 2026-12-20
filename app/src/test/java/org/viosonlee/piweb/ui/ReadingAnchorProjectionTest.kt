package org.viosonlee.piweb.ui

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.ChatMessage
import org.viosonlee.piweb.api.TranscriptHistoryEntry
import org.viosonlee.piweb.api.TranscriptHistoryPage

class ReadingAnchorProjectionTest {
    private val scope = BookmarkScope(UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68"),
        "local", "p", "w", "s", "/repo")
    private fun row(id: String) = ChatMessage("assistant", emptyList(), entryId = id)
    private fun record(r: ChatMessage) = TranscriptHistoryEntry("""{"role":"assistant","entryId":"${r.entryId}"}""", r)
    private fun page(vararg rows: ChatMessage) = TranscriptHistoryPage(0, rows.size, rows.map(::record))
    private fun anchor(id: String) = ReadingBookmark.Anchor(checkNotNull(bookmarkEntryKey(scope, "assistant", id)), 0)

    @Test fun onlyExactCommittedObjectsCanLocateAValidAnchor() {
        val first = row("one")
        val second = row("two")
        val projection = ReadingAnchorProjection(page(first, second), scope)
        assertEquals(BookmarkAnchorMatch.Found(1), projection.locate(anchor("two"), listOf(first, second)))
        assertEquals(BookmarkAnchorMatch.Missing, projection.locate(anchor("two"), listOf(first, second.copy())))
        assertNull(projection.keyOf(second.copy()))
    }

    @Test fun duplicateRecordsRemainAmbiguousEvenIfOnlyOneIsDrawn() {
        val a = row("one")
        val b = row("one")
        val p = ReadingAnchorProjection(page(a, b), scope)
        assertNull(p.keyOf(a))
        assertEquals(BookmarkAnchorMatch.Ambiguous, p.locate(anchor("one"), listOf(a)))
        assertEquals(BookmarkAnchorMatch.Ambiguous, ReadingAnchorProjection(page(a, a), scope).locate(anchor("one"), listOf(a)))
    }

    @Test fun readingSearchRescansReplacementButNotRetainedPrefix() {
        val current = row("target")
        val later = row("later")
        val tail = TranscriptHistoryPage(100, 102, listOf(record(current), record(later)))
        val seek = ReadingBookmarkSearch(scope, anchor("target"))
        assertEquals(BookmarkAnchorMatch.Missing, seek.match(tail, listOf(current.copy(), later)))
        assertEquals(BookmarkAnchorMatch.Found(0), seek.match(tail, listOf(current, later)))
        val older = row("older")
        val prepended = TranscriptHistoryPage(99, 102, listOf(record(older)) + tail.entries)
        assertEquals(BookmarkAnchorMatch.Found(1), seek.match(prepended, listOf(older, current, later)))
        val duplicate = row("target")
        val ambiguous = TranscriptHistoryPage(98, 102, listOf(record(duplicate)) + prepended.entries)
        assertEquals(BookmarkAnchorMatch.Ambiguous, seek.match(ambiguous, listOf(older, current, later)))
        val fresh = row("target")
        val replacement = TranscriptHistoryPage(100, 102, listOf(record(fresh), record(later)))
        assertEquals(BookmarkAnchorMatch.Found(0), seek.match(replacement, listOf(fresh, later)))
    }
}
