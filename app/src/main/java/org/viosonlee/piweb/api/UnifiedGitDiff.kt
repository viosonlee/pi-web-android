package org.viosonlee.piweb.api

/** 上流 git/browser/unifiedDiff.ts の行分類に対応する。 */
internal enum class UnifiedGitLineKind { META, HUNK, CONTEXT, ADD, REMOVE, MARKER }

internal data class UnifiedGitLine(
    val kind: UnifiedGitLineKind,
    val text: String,
    val oldNumber: Long? = null,
    val newNumber: Long? = null,
)

internal data class UnifiedGitPreview(
    val lines: List<UnifiedGitLine>,
    val truncated: Boolean,
    val lineNumberDigits: Int,
)

private val unifiedHunk = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

/**
 * 行番号は hunk ごとにリセットする。0 行側は番号を割り当てない。
 * 表示上限は原文の保持/コピーには影響しない。
 */
internal fun unifiedGitPreview(
    input: String,
    serverTruncated: Boolean,
    maxLines: Int = 15_000,
    maxLineLength: Int = 4_000,
): UnifiedGitPreview {
    require(maxLines > 0 && maxLineLength > 0)
    if (input.isEmpty()) return UnifiedGitPreview(emptyList(), serverTruncated, 1)
    val lines = ArrayList<UnifiedGitLine>(minOf(maxLines, 128))
    var truncated = serverTruncated
    var digits = 1
    var hunk: UnifiedHunk? = null
    val iterator = input.lineSequence().iterator()
    while (iterator.hasNext()) {
        val raw = iterator.next()
        // 終端改行を別の空行として表示しない（途中の空行は保持）。
        if (raw.isEmpty() && !iterator.hasNext()) break
        if (lines.size == maxLines) {
            truncated = true
            break
        }
        val text = if (raw.length <= maxLineLength) raw else {
            truncated = true
            val end = if (raw[maxLineLength - 1].isHighSurrogate() && raw[maxLineLength].isLowSurrogate())
                maxLineLength - 1 else maxLineLength
            raw.take(end) + "…"
        }
        val header = unifiedHunk.find(raw)
        val nextHunk = header?.let(::parseUnifiedHunk)
        val active = hunk
        val line = when {
            nextHunk != null -> {
                hunk = nextHunk
                UnifiedGitLine(UnifiedGitLineKind.HUNK, text)
            }
            active != null && raw.startsWith('\\') -> UnifiedGitLine(UnifiedGitLineKind.MARKER, text)
            active != null && active.newRemaining > 0 && raw.startsWith('+') -> {
                active.newRemaining--
                UnifiedGitLine(UnifiedGitLineKind.ADD, text, newNumber = active.newNumber++)
            }
            active != null && active.oldRemaining > 0 && raw.startsWith('-') -> {
                active.oldRemaining--
                UnifiedGitLine(UnifiedGitLineKind.REMOVE, text, oldNumber = active.oldNumber++)
            }
            active != null && active.oldRemaining > 0 && active.newRemaining > 0 && raw.startsWith(' ') -> {
                active.oldRemaining--
                active.newRemaining--
                UnifiedGitLine(UnifiedGitLineKind.CONTEXT, text, active.oldNumber++, active.newNumber++)
            }
            else -> {
                hunk = null
                UnifiedGitLine(UnifiedGitLineKind.META, text)
            }
        }
        digits = maxOf(digits, line.oldNumber?.toString()?.length ?: 0, line.newNumber?.toString()?.length ?: 0)
        lines += line
    }
    return UnifiedGitPreview(lines, truncated, digits)
}

private data class UnifiedHunk(
    var oldNumber: Long,
    var oldRemaining: Long,
    var newNumber: Long,
    var newRemaining: Long,
)

private fun parseUnifiedHunk(header: MatchResult): UnifiedHunk? {
    val old = header.groupValues[1].toLongOrNull() ?: return null
    val oldCount = header.groupValues[2].ifEmpty { "1" }.toLongOrNull() ?: return null
    val new = header.groupValues[3].toLongOrNull() ?: return null
    val newCount = header.groupValues[4].ifEmpty { "1" }.toLongOrNull() ?: return null
    if (old > Long.MAX_VALUE - oldCount || new > Long.MAX_VALUE - newCount) return null
    return UnifiedHunk(old, oldCount, new, newCount)
}
