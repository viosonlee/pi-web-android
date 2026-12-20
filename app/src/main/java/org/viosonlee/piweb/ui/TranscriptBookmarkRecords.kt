package org.viosonlee.piweb.ui

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val BOOKMARK_LIMIT = 128
private const val STORE_MAX_UNITS = 32_768

/** One randomly bound local connection can never address another's bookmark file. */
internal fun transcriptBookmarkFileName(connection: UUID): String? =
    connection.takeIf { it.version() == 4 && it.variant() == 2 }
        ?.let { "piweb-reading-v1-$it.json" }

/** Bounded, oldest-write first. Records contain only opaque scope keys and marks. */
internal class TranscriptBookmarkRecords private constructor(
    private val entries: Map<String, ReadingBookmark>,
) {
    val size: Int get() = entries.size

    operator fun get(key: String): ReadingBookmark? = entries[key]

    fun withBookmark(key: String, bookmark: ReadingBookmark): TranscriptBookmarkRecords? {
        if (!isTranscriptBookmarkStorageKey(key) || encodeBookmark(bookmark) == null) return null
        val next = LinkedHashMap(entries)
        next.remove(key)
        next[key] = bookmark
        if (next.size > BOOKMARK_LIMIT) next.remove(next.keys.first())
        return TranscriptBookmarkRecords(next)
    }

    fun encode(): String {
        val items = JSONArray()
        for ((key, value) in entries) items.put(JSONArray().put(key).put(checkNotNull(encodeBookmark(value))))
        return JSONObject().put("version", 1).put("entries", items).toString()
    }

    companion object {
        fun empty(): TranscriptBookmarkRecords = TranscriptBookmarkRecords(emptyMap())

        fun decode(text: String): TranscriptBookmarkRecords? {
            if (text.length > STORE_MAX_UNITS) return null
            val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
            if (root.opt("version") != 1 || root.length() != 2) return null
            val items = root.optJSONArray("entries") ?: return null
            if (items.length() > BOOKMARK_LIMIT) return null
            val values = linkedMapOf<String, ReadingBookmark>()
            for (i in 0 until items.length()) {
                val item = items.optJSONArray(i)?.takeIf { it.length() == 2 } ?: return null
                val key = (item.opt(0) as? String)?.takeIf(::isTranscriptBookmarkStorageKey) ?: return null
                val mark = (item.opt(1) as? String)?.let(::decodeBookmark) ?: return null
                if (values.put(key, mark) != null) return null
            }
            return TranscriptBookmarkRecords(values)
        }
    }
}
