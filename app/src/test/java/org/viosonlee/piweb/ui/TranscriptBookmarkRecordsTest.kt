package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TranscriptBookmarkRecordsTest {
    private fun key(n: Int) = "piweb:transcript-position:v1:" + n.toString(16).padStart(64, '0')

    @Test fun exactScopeOnlyAndNoReadSideEffectsAfterRoundTrip() {
        val anchor = ReadingBookmark.Anchor("a".repeat(64), -42)
        val a = checkNotNull(TranscriptBookmarkRecords.empty().withBookmark(key(1), anchor))
        val restored = checkNotNull(TranscriptBookmarkRecords.decode(a.encode()))
        assertEquals(anchor, restored[key(1)])
        assertNull(restored[key(2)])
        assertEquals(a.encode(), restored.encode())
    }

    @Test fun writesEvictTheOldestRecordAndRewritesRefreshItsOrder() {
        var rows = TranscriptBookmarkRecords.empty()
        for (i in 1..128) rows = checkNotNull(rows.withBookmark(key(i), ReadingBookmark.Bottom))
        rows = checkNotNull(rows.withBookmark(key(1), ReadingBookmark.Bottom))
        rows = checkNotNull(rows.withBookmark(key(129), ReadingBookmark.Bottom))
        assertEquals(128, rows.size)
        assertNotNull(rows[key(1)])
        assertNull(rows[key(2)])
        assertNotNull(rows[key(129)])
    }

    @Test fun duplicateKeysUnknownVersionAndMalformedMarksAreUnavailable() {
        fun doc(entries: String) = """{"version":1,"entries":[$entries]}"""
        val row = """["${key(1)}","v1:b"]"""
        assertNull(TranscriptBookmarkRecords.decode(doc("$row,$row")))
        assertNull(TranscriptBookmarkRecords.decode(doc("""["${key(1)}","unknown"]""")))
        assertNull(TranscriptBookmarkRecords.decode(doc("""["literal/session/path","v1:b"]""")))
        assertNull(TranscriptBookmarkRecords.decode(doc(row).replace("version\":1", "version\":2")))
        assertNull(TranscriptBookmarkRecords.decode(" ".repeat(32_769)))
        assertNull(TranscriptBookmarkRecords.empty().withBookmark("raw account", ReadingBookmark.Bottom))
    }

    @Test fun localIncarnationsHaveDifferentFileNames() {
        val a = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
        val b = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")
        assertNotEquals(transcriptBookmarkFileName(a), transcriptBookmarkFileName(b))
        assertNull(transcriptBookmarkFileName(UUID(0, 0)))
    }
    @Test fun realScopeKeyIsAcceptedByTheStoreCodec() {
        val scope = BookmarkScope(UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68"), "local", "p", "w", "s", "/repo")
        val actualKey = checkNotNull(bookmarkStorageKey(scope))
        val rows = checkNotNull(TranscriptBookmarkRecords.empty().withBookmark(actualKey, ReadingBookmark.Bottom))
        assertEquals(ReadingBookmark.Bottom, TranscriptBookmarkRecords.decode(rows.encode())?.get(actualKey))
    }
}
