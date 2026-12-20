package org.viosonlee.piweb.ui

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class TranscriptReadingBookmarkTest {
    private val scope = BookmarkScope(UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68"), "local", "p", "w", "s", "/selected")

    @Test fun scopeAndFieldBoundariesDoNotAlias() {
        val key = bookmarkStorageKey(scope)
        assertNotNull(key)
        assertNotEquals(key, bookmarkStorageKey(scope.copy(machine = "other")))
        assertNotEquals(key, bookmarkStorageKey(scope.copy(project = "other")))
        assertNotEquals(key, bookmarkStorageKey(scope.copy(workspace = "other")))
        assertNotEquals(key, bookmarkStorageKey(scope.copy(session = "other")))
        assertNotEquals(key, bookmarkStorageKey(scope.copy(cwd = "/other")))
        assertNotEquals(key, bookmarkStorageKey(scope.copy(connection = UUID.randomUUID())))
        assertNotEquals(bookmarkStorageKey(scope.copy(project = "ab", workspace = "c")),
            bookmarkStorageKey(scope.copy(project = "a", workspace = "bc")))
        assertFalse(checkNotNull(key).contains("/selected"))
        assertNull(bookmarkStorageKey(scope.copy(session = "")))
    }

    @Test fun entryKeysAreSpecificToRoleAndScope() {
        val key = bookmarkEntryKey(scope, "assistant", "committed-1")
        assertNotNull(key)
        assertNotEquals(key, bookmarkEntryKey(scope, "user", "committed-1"))
        assertNotEquals(key, bookmarkEntryKey(scope.copy(session = "other"), "assistant", "committed-1"))
        assertNull(bookmarkEntryKey(scope, "assistant", ""))
        assertNull(bookmarkEntryKey(scope, "unknown", "committed-1"))
    }

    @Test fun serializationIsStrictAndVersioned() {
        val key = checkNotNull(bookmarkEntryKey(scope, "user", "1"))
        for (offset in listOf(-20, 0, 53, 262144)) {
            val anchor = ReadingBookmark.Anchor(key, offset)
            assertEquals(anchor, decodeBookmark(checkNotNull(encodeBookmark(anchor))))
        }
        assertEquals(ReadingBookmark.Bottom, decodeBookmark("v1:b"))
        assertNull(decodeBookmark("v2:b"))
        assertNull(decodeBookmark("v1:a:$key:-0"))
        assertNull(decodeBookmark("v1:a:$key:01"))
        assertNull(decodeBookmark("v1:a:$key:262145"))
        assertNull(decodeBookmark("v1:a:${key.uppercase()}:1"))
        assertNull(decodeBookmark("v1:a:$key:1:other"))
    }

    @Test fun onlyOneCommittedIdentityCanResolve() {
        val key = checkNotNull(bookmarkEntryKey(scope, "user", "1"))
        val anchor = ReadingBookmark.Anchor(key, 0)
        assertEquals(BookmarkAnchorMatch.Missing, locateBookmarkAnchor(anchor, listOf(null)))
        assertEquals(BookmarkAnchorMatch.Found(1), locateBookmarkAnchor(anchor, listOf(null, key)))
        assertEquals(BookmarkAnchorMatch.Ambiguous, locateBookmarkAnchor(anchor, listOf(key, null, key)))
    }

    @Test fun signedOffsetIsBoundedAndRoundsBelowADp() {
        val units = checkNotNull(bookmarkOffsetUnits(-2.2f))
        assertTrue(kotlin.math.abs(checkNotNull(bookmarkOffsetDp(units)) + 2.2f) < 0.0625f)
        assertNull(bookmarkOffsetUnits(Float.NaN))
        assertNull(bookmarkOffsetUnits(Float.POSITIVE_INFINITY))
        assertNull(bookmarkOffsetUnits(20_000f))
        assertNull(bookmarkOffsetDp(Int.MIN_VALUE))
    }
}
