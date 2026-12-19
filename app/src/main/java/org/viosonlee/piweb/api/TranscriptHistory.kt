package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject

/** サーバーのオフセットは表示行数ではなく、非表示レコードも含む生配列の位置。 */
internal data class TranscriptHistoryEntry(val wire: String?, val message: ChatMessage?)

internal data class TranscriptHistoryPage(
    val start: Int,
    val total: Int,
    val entries: List<TranscriptHistoryEntry>,
) {
    init {
        require(start >= 0 && total >= start && entries.size <= total - start)
    }

    val end: Int get() = start + entries.size
    val messages: List<ChatMessage> get() = entries.mapNotNull { it.message }
}

internal fun parseTranscriptHistoryPage(root: JSONObject, requireCursor: Boolean = false): TranscriptHistoryPage {
    val raw = if (requireCursor) root.getJSONArray("messages") else root.optJSONArray("messages") ?: JSONArray()
    val start = if (requireCursor) root.getInt("start") else root.optInt("start", 0)
    val total = if (requireCursor) root.getInt("total") else root.optInt("total", start + raw.length())
    return TranscriptHistoryPage(start, total, (0 until raw.length()).map { index ->
        val row = raw.optJSONObject(index)
        TranscriptHistoryEntry(row?.toString(), row?.takeIf { PiWebClient.isVisible(it) }?.let { PiWebClient.parseMessage(it) })
    })
}

/** 隣接ページのみを採用し、欠落・重複や別の履歴の応答でカーソルを動かさない。 */
internal fun TranscriptHistoryPage.prependEarlier(earlier: TranscriptHistoryPage): TranscriptHistoryPage? {
    if (earlier.start >= start || earlier.end != start || earlier.total < end) return null
    return TranscriptHistoryPage(earlier.start, maxOf(total, earlier.total), earlier.entries + entries)
}

/**
 * 切断中に分岐変更を見逃すことがあるため、重なった生レコードが一致した場合だけ
 * 再接続前の長い履歴を保持する。最新スナップショットの total が優先。
 */
internal fun TranscriptHistoryPage?.mergeFreshTail(fresh: TranscriptHistoryPage): TranscriptHistoryPage {
    val old = this ?: return fresh
    if (fresh.start <= old.start || old.end > fresh.total || old.end > fresh.end) return fresh
    val overlapEnd = minOf(old.end, fresh.end)
    if (fresh.start >= overlapEnd) return fresh
    for (index in fresh.start until overlapEnd) {
        val wire = old.entries[index - old.start].wire
        if (wire == null || wire != fresh.entries[index - fresh.start].wire) return fresh
    }
    return TranscriptHistoryPage(old.start, fresh.total, old.entries.take(fresh.start - old.start) + fresh.entries)
}
