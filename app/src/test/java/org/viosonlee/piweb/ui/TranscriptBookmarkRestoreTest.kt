package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test

class TranscriptBookmarkRestoreTest {
    private val anchor = ReadingBookmark.Anchor("a".repeat(64), -32)

    @Test fun aKnownPositionDoesNotRestoreUntilTheCurrentLayoutExists() {
        val r = TranscriptBookmarkRestore()
        assertEquals(RestoreViewportAction.Wait, r.next(true, BookmarkAnchorMatch.Found(0), 10))
        r.loaded(anchor, available = true)
        assertEquals(RestoreViewportAction.Wait, r.next(false, BookmarkAnchorMatch.Found(1), 10))
        assertEquals(RestoreViewportAction.PlaceAnchor(2, -32), r.next(true, BookmarkAnchorMatch.Found(2), 10))
        assertFalse(r.maySave)
        r.placementFinished(true)
        assertTrue(r.maySave)
    }

    @Test fun keepsReadingMonotonicPagesUntilTheBeginning() {
        val r = TranscriptBookmarkRestore()
        r.loaded(anchor, true)
        for (before in listOf(700, 600, 500, 400, 300, 200, 100)) {
            assertEquals(RestoreViewportAction.ReadBefore(before), r.next(true, BookmarkAnchorMatch.Missing, before))
            assertEquals(RestoreViewportAction.Wait, r.next(true, BookmarkAnchorMatch.Missing, before))
            r.pageFinished(before, before - 100)
        }
        assertEquals(RestoreViewportAction.Release, r.next(true, BookmarkAnchorMatch.Missing, 0))
        assertFalse(r.maySave)
    }

    @Test fun manualNavigationInvalidatesLateReads() {
        val r = TranscriptBookmarkRestore()
        r.loaded(anchor, true)
        assertEquals(RestoreViewportAction.ReadBefore(200), r.next(true, BookmarkAnchorMatch.Missing, 200))
        r.invalidate()
        r.pageFinished(200, 100)
        assertNull(r.restoreCursor)
        assertFalse(r.maySave)
        r.userPositionApplied()
        assertTrue(r.maySave)
    }

    @Test fun failedProgressCannotOverwriteOriginalPosition() {
        for (end in listOf(100, null)) {
            val r = TranscriptBookmarkRestore()
            r.loaded(anchor, true)
            r.next(true, BookmarkAnchorMatch.Missing, 100)
            r.pageFinished(100, end)
            assertFalse(r.active)
            assertFalse(r.maySave)
        }
    }

    @Test fun onlySuccessfulPhysicalBottomMakesSaveReady() {
        val r = TranscriptBookmarkRestore()
        r.loaded(ReadingBookmark.Bottom, true)
        assertEquals(RestoreViewportAction.PlaceBottom, r.next(true, BookmarkAnchorMatch.Missing, 100))
        assertFalse(r.maySave)
        r.placementFinished(true)
        assertTrue(r.maySave)
    }
}
