package org.viosonlee.piweb.api

import org.json.JSONObject

internal data class CommittedReadingIdentity(val role: String, val entryId: String)

/** A rendered row is eligible only when owned by the currently verified committed page. */
internal fun TranscriptHistoryPage.committedReadingIdentity(row: ChatMessage): CommittedReadingIdentity? {
    return entries.singleOrNull { it.message === row }?.readingIdentity()
}

internal fun TranscriptHistoryEntry.readingIdentity(): CommittedReadingIdentity? {
    val row = message ?: return null
    if (row.privateRecord != null) return null
    val wire = wire?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val role = wire.opt("role") as? String ?: return null
    if (role != row.role || role !in setOf("user", "assistant", "toolResult")) return null
    val entryId = wire.opt("entryId") as? String ?: return null
    if (entryId != row.entryId || entryId.isBlank() || entryId.length > 512 ||
        entryId.any { it.isISOControl() } || !Charsets.UTF_8.newEncoder().canEncode(entryId)) return null
    return CommittedReadingIdentity(role, entryId)
}
