package org.viosonlee.piweb.ui

import java.util.IdentityHashMap
import org.viosonlee.piweb.api.ChatMessage
import org.viosonlee.piweb.api.TranscriptHistoryEntry
import org.viosonlee.piweb.api.TranscriptHistoryPage
import org.viosonlee.piweb.api.readingIdentity

/** Build once for a verified committed page; neither body text nor wire data is stored here. */
internal class ReadingAnchorProjection(page: TranscriptHistoryPage, scope: BookmarkScope) {
    private val roles = IdentityHashMap<ChatMessage, String>()
    private val count = HashMap<String, Int>()

    init {
        val namespace = bookmarkStorageKey(scope)
        for (record in page.entries) {
            if (namespace == null) break
            val row = record.message ?: continue
            val identity = record.readingIdentity() ?: continue
            val key = bookmarkEntryKeyInNamespace(namespace, identity.role, identity.entryId) ?: continue
            count[key] = 1 + (count[key] ?: 0)
            roles[row] = key
        }
    }

    fun keyOf(row: ChatMessage): String? = roles[row]?.takeIf { count[it] == 1 }

    fun locate(anchor: ReadingBookmark.Anchor, drawn: List<ChatMessage>): BookmarkAnchorMatch {
        if (encodeBookmark(anchor) == null || (count[anchor.entry] ?: 0) > 1) {
            return BookmarkAnchorMatch.Ambiguous
        }
        return locateBookmarkAnchor(anchor, drawn.map(::keyOf))
    }
}

/** The normal paginator keeps the retained records by reference. Scan only each new prefix. */
internal class ReadingBookmarkSearch(scope: BookmarkScope, private val anchor: ReadingBookmark.Anchor) {
    private val namespace = bookmarkStorageKey(scope)
    private var oldStart = -1
    private var oldFirst: TranscriptHistoryEntry? = null
    private var target: ChatMessage? = null
    private var duplicate = false

    fun match(page: TranscriptHistoryPage, drawn: List<ChatMessage>): BookmarkAnchorMatch {
        val binding = namespace ?: return BookmarkAnchorMatch.Ambiguous
        if (encodeBookmark(anchor) == null) return BookmarkAnchorMatch.Ambiguous
        val prefixSize = oldStart - page.start
        val retained = oldFirst != null && prefixSize >= 0 && page.entries.getOrNull(prefixSize) === oldFirst
        if (!retained) {
            target = null
            duplicate = false
        }
        val count = if (retained) prefixSize else page.entries.size
        for (i in 0 until count) {
            val entry = page.entries[i]
            val row = entry.message ?: continue
            val identity = entry.readingIdentity() ?: continue
            if (bookmarkEntryKeyInNamespace(binding, identity.role, identity.entryId) == anchor.entry) {
                if (target != null) duplicate = true else target = row
            }
        }
        oldStart = page.start
        oldFirst = page.entries.firstOrNull()
        if (duplicate) return BookmarkAnchorMatch.Ambiguous
        val owned = target ?: return BookmarkAnchorMatch.Missing
        val index = drawn.indexOfFirst { it === owned }
        return if (index >= 0) BookmarkAnchorMatch.Found(index) else BookmarkAnchorMatch.Missing
    }
}
