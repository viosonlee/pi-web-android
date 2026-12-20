package org.viosonlee.piweb.ui

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.roundToInt

internal data class BookmarkScope(
    val connection: UUID,
    val machine: String,
    val project: String,
    val workspace: String,
    val session: String,
    val cwd: String,
)

internal sealed interface ReadingBookmark {
    data object Bottom : ReadingBookmark
    data class Anchor(val entry: String, val offsetUnits: Int) : ReadingBookmark
}

private const val KEY_PREFIX = "piweb:transcript-position:v1:"
private const val UNIT = 16
private const val MAX_OFFSET = 16_384 * UNIT
private val opaqueHex = Regex("[0-9a-f]{64}")
private val decimal = Regex("0|-?[1-9][0-9]{0,6}")

internal fun isTranscriptBookmarkStorageKey(value: String): Boolean =
    value.startsWith(KEY_PREFIX) && value.length == KEY_PREFIX.length + 64 &&
        opaqueHex.matches(value.substring(KEY_PREFIX.length))

internal fun bookmarkStorageKey(scope: BookmarkScope): String? {
    if (scope.connection.version() != 4 || scope.connection.variant() != 2) return null
    val fields = listOf(scope.machine, scope.project, scope.workspace, scope.session, scope.cwd)
    if (fields.any { !bookmarkField(it, 4096) }) return null
    return KEY_PREFIX + bookmarkHash("scope-v1", listOf(scope.connection.toString()) + fields)
}

/** The caller supplies typed, committed-history identity. Never supply a live/derived row ID. */
internal fun bookmarkEntryKey(scope: BookmarkScope, role: String, entryId: String): String? {
    val namespace = bookmarkStorageKey(scope) ?: return null
    return bookmarkEntryKeyInNamespace(namespace, role, entryId)
}

internal fun bookmarkEntryKeyInNamespace(namespace: String, role: String, entryId: String): String? {
    if ((role != "user" && role != "assistant" && role != "toolResult") || !bookmarkField(entryId, 512)) return null
    return bookmarkHash("entry-v1", listOf(namespace, role, entryId))
}

internal fun bookmarkOffsetUnits(dp: Float): Int? =
    (dp * UNIT).takeIf { it.isFinite() && it in -MAX_OFFSET.toFloat()..MAX_OFFSET.toFloat() }?.roundToInt()

internal fun bookmarkOffsetDp(units: Int): Float? =
    units.takeIf { it in -MAX_OFFSET..MAX_OFFSET }?.div(UNIT.toFloat())

internal fun encodeBookmark(bookmark: ReadingBookmark): String? = when (bookmark) {
    ReadingBookmark.Bottom -> "v1:b"
    is ReadingBookmark.Anchor ->
        if (opaqueHex.matches(bookmark.entry) && bookmark.offsetUnits in -MAX_OFFSET..MAX_OFFSET) {
            "v1:a:${bookmark.entry}:${bookmark.offsetUnits}"
        } else null
}

internal fun decodeBookmark(value: String): ReadingBookmark? {
    if (value == "v1:b") return ReadingBookmark.Bottom
    if (value.length !in 71..77 || !value.startsWith("v1:a:")) return null
    val fields = value.split(':', limit = 5)
    if (fields.size != 4 || !opaqueHex.matches(fields[2]) || !decimal.matches(fields[3])) return null
    val offset = fields[3].toIntOrNull()?.takeIf { it in -MAX_OFFSET..MAX_OFFSET } ?: return null
    return ReadingBookmark.Anchor(fields[2], offset)
}

internal sealed interface BookmarkAnchorMatch {
    data class Found(val rowIndex: Int) : BookmarkAnchorMatch
    data object Missing : BookmarkAnchorMatch
    data object Ambiguous : BookmarkAnchorMatch
}

/** A null entry in the visible model has no usable committed identity, never a positional fallback. */
internal fun locateBookmarkAnchor(anchor: ReadingBookmark.Anchor, rowKeys: List<String?>): BookmarkAnchorMatch {
    if (encodeBookmark(anchor) == null) return BookmarkAnchorMatch.Ambiguous
    var found = -1
    for ((index, key) in rowKeys.withIndex()) {
        if (key == anchor.entry) {
            if (found >= 0) return BookmarkAnchorMatch.Ambiguous
            found = index
        }
    }
    return if (found < 0) BookmarkAnchorMatch.Missing else BookmarkAnchorMatch.Found(found)
}

private fun bookmarkField(value: String, max: Int): Boolean =
    value.isNotBlank() && value.length <= max && !value.any { it.isISOControl() } &&
        Charsets.UTF_8.newEncoder().canEncode(value)

private fun bookmarkHash(domain: String, fields: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in listOf(domain) + fields) {
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    val hex = "0123456789abcdef"
    val raw = digest.digest()
    return buildString(raw.size * 2) {
        for (byte in raw) {
            val v = byte.toInt() and 255
            append(hex[v ushr 4])
            append(hex[v and 15])
        }
    }
}
