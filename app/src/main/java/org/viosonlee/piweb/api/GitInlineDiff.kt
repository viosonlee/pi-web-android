package org.viosonlee.piweb.api

import java.util.regex.Pattern

/** 行先頭の +/- を含む表示文字列に対する UTF-16 の半開区間。 */
internal data class GitInlineRange(val start: Int, val endExclusive: Int)

private const val MAX_LINE_UNITS = 5_000
private const val MAX_BLOCK_LINES = 20
private const val MAX_PAIR_CELLS = 250_000
private const val MAX_PREVIEW_CELLS = 4_000_000
private const val MIN_PAIR_SIMILARITY = 0.25
private const val MIN_INLINE_SIMILARITY = 0.20
private val graphemePattern = runCatching { Pattern.compile("\\X") }.getOrNull()

/**
 * 上流 unifiedDiff.ts に沿い、連続する削除行と直後の追加行だけを照合する。
 * 長い行、巨大な変更ブロック、編集行列の上限を越えた場合でも表示・コピー原文は変えない。
 */
internal fun gitInlineChangedRanges(lines: List<UnifiedGitLine>): Map<Int, List<GitInlineRange>> {
    val pattern = graphemePattern ?: return emptyMap()
    val budget = InlineMatrixBudget()
    val marked = linkedMapOf<Int, List<GitInlineRange>>()
    var cursor = 0
    while (cursor < lines.size) {
        if (lines[cursor].kind != UnifiedGitLineKind.REMOVE) {
            cursor++
            continue
        }
        val removedStart = cursor
        while (cursor < lines.size && lines[cursor].kind == UnifiedGitLineKind.REMOVE) cursor++
        val addedStart = cursor
        while (cursor < lines.size && lines[cursor].kind == UnifiedGitLineKind.ADD) cursor++
        if (addedStart == cursor || cursor - removedStart > MAX_BLOCK_LINES) continue
        val removed = (removedStart until addedStart).map { indexedLine(pattern, lines, it, '-') }
        val added = (addedStart until cursor).map { indexedLine(pattern, lines, it, '+') }
        if (removed.size == 1 && added.size > 1 || added.size == 1 && removed.size > 1) {
            var nearest: ComparedLines? = null
            var best = MIN_PAIR_SIMILARITY
            val iter = if (removed.size == 1) added.asSequence().map { removed[0] to it }
                else removed.asSequence().map { it to added[0] }
            for ((old, new) in iter) {
                val candidate = compareInlineLines(old, new, budget) ?: continue
                if (candidate.similarity > best) {
                    nearest = candidate
                    best = candidate.similarity
                }
            }
            nearest?.appendTo(marked)
        } else {
            for (i in 0 until minOf(removed.size, added.size)) {
                val candidate = compareInlineLines(removed[i], added[i], budget) ?: continue
                if (removed.size == added.size || candidate.similarity >= MIN_PAIR_SIMILARITY) {
                    candidate.appendTo(marked)
                }
            }
        }
    }
    return marked
}

private class InlineMatrixBudget {
    private var remaining = MAX_PREVIEW_CELLS

    fun canAllocate(oldLength: Int, newLength: Int): Boolean {
        if (oldLength * newLength > MAX_PAIR_CELLS) return false
        val cells = (oldLength + 1) * (newLength + 1)
        if (cells > remaining) return false
        remaining -= cells
        return true
    }
}

private data class InlineLine(val index: Int, val text: String, val units: List<InlineUnit>)
private data class InlineUnit(val text: String, val start: Int, val endExclusive: Int)

private fun indexedLine(pattern: Pattern, lines: List<UnifiedGitLine>, index: Int, prefix: Char): InlineLine? {
    val text = lines[index].text
    if (text.length > MAX_LINE_UNITS + 1 || text.firstOrNull() != prefix) return null
    val matcher = pattern.matcher(text).region(1, text.length)
    val units = buildList {
        while (matcher.find()) add(InlineUnit(matcher.group(), matcher.start(), matcher.end()))
    }
    return InlineLine(index, text.substring(1), units)
}

private class ComparedLines(
    val old: InlineLine,
    val new: InlineLine,
    val unchangedCount: Int,
    val oldChanged: List<GitInlineRange>,
    val newChanged: List<GitInlineRange>,
) {
    private val longest = maxOf(old.units.size, new.units.size)
    val similarity = if (longest == 0) 1.0 else unchangedCount.toDouble() / longest

    fun appendTo(target: MutableMap<Int, List<GitInlineRange>>) {
        if (old.text == new.text || longest >= 20 && similarity < MIN_INLINE_SIMILARITY) return
        if (oldChanged.isNotEmpty()) target[old.index] = oldChanged
        if (newChanged.isNotEmpty()) target[new.index] = newChanged
    }
}

private fun compareInlineLines(old: InlineLine?, new: InlineLine?, budget: InlineMatrixBudget): ComparedLines? {
    if (old == null || new == null) return null
    if (old.text == new.text) return ComparedLines(old, new, old.units.size, emptyList(), emptyList())
    val a = old.units
    val b = new.units
    val shared = minOf(a.size, b.size)
    var prefix = 0
    while (prefix < shared && a[prefix].text == b[prefix].text) prefix++
    var suffix = 0
    while (suffix < shared - prefix && a[a.lastIndex - suffix].text == b[b.lastIndex - suffix].text) suffix++
    val aSize = a.size - prefix - suffix
    val bSize = b.size - prefix - suffix
    var sharedCount = prefix + suffix
    val removed = mutableListOf<GitInlineRange>()
    val added = mutableListOf<GitInlineRange>()

    if (aSize == 0 || bSize == 0 || !budget.canAllocate(aSize, bSize)) {
        if (aSize > 0) removed += GitInlineRange(a[prefix].start, a[prefix + aSize - 1].endExclusive)
        if (bSize > 0) added += GitInlineRange(b[prefix].start, b[prefix + bSize - 1].endExclusive)
    } else {
        val width = bSize + 1
        val lcs = IntArray((aSize + 1) * width)
        for (ai in aSize - 1 downTo 0) {
            for (bi in bSize - 1 downTo 0) {
                val cell = ai * width + bi
                lcs[cell] = if (a[prefix + ai].text == b[prefix + bi].text) 1 + lcs[cell + width + 1]
                    else maxOf(lcs[cell + width], lcs[cell + 1])
            }
        }
        sharedCount += lcs[0]
        var ai = 0
        var bi = 0
        while (ai < aSize || bi < bSize) {
            if (ai < aSize && bi < bSize && a[prefix + ai].text == b[prefix + bi].text) {
                ai++
                bi++
            } else if (bi == bSize || ai < aSize && lcs[(ai + 1) * width + bi] >= lcs[ai * width + bi + 1]) {
                // 上流と同じく LCS 同点は削除側を先に進める。
                removed.addInlineUnit(a[prefix + ai++])
            } else {
                added.addInlineUnit(b[prefix + bi++])
            }
        }
    }
    return ComparedLines(old, new, sharedCount, removed, added)
}

private fun MutableList<GitInlineRange>.addInlineUnit(unit: InlineUnit) {
    val previous = lastOrNull()
    if (previous?.endExclusive == unit.start) this[lastIndex] = GitInlineRange(previous.start, unit.endExclusive)
    else add(GitInlineRange(unit.start, unit.endExclusive))
}
