package org.viosonlee.piweb.ui

/** Top-level fences for the lightweight Markdown view; not a complete Markdown grammar. */
internal sealed interface MarkdownSourceBlock {
    data class Prose(val line: String) : MarkdownSourceBlock

    data class Fence(
        val language: String?,
        /** Text between delimiter lines, exactly as supplied, minus the closing line separator. */
        val source: String,
        /** A streamed opening without a valid closing fence must remain raw source. */
        val closed: Boolean,
    ) : MarkdownSourceBlock
}

private data class SourceLine(val start: Int, val end: Int, val next: Int)
private data class FenceMarker(val char: Char, val count: Int, val suffixStart: Int)

private fun String.sourceLine(start: Int): SourceLine {
    var end = start
    while (end < length && this[end] != '\n' && this[end] != '\r') end++
    val next = when {
        end == length -> end
        this[end] == '\r' && getOrNull(end + 1) == '\n' -> end + 2
        else -> end + 1
    }
    return SourceLine(start, end, next)
}

private fun String.fenceMarker(line: SourceLine): FenceMarker? {
    var marker = line.start
    while (marker < line.end && this[marker] == ' ' && marker - line.start < 4) marker++
    if (marker == line.end || marker - line.start > 3) return null
    val char = this[marker]
    if (char != '`' && char != '~') return null
    var end = marker
    while (end < line.end && this[end] == char) end++
    return if (end - marker >= 3) FenceMarker(char, end - marker, end) else null
}

internal fun parseMarkdownSourceBlocks(text: String): List<MarkdownSourceBlock> = buildList {
    var cursor = 0
    while (cursor < text.length) {
        val line = text.sourceLine(cursor)
        cursor = line.next
        val opening = text.fenceMarker(line)
        val info = opening?.let { text.substring(it.suffixStart, line.end) }
        if (opening == null || info == null || (opening.char == '`' && '`' in info)) {
            add(MarkdownSourceBlock.Prose(text.substring(line.start, line.end)))
            continue
        }

        val language = info.trim().takeWhile { !it.isWhitespace() }.takeIf { it.isNotEmpty() }
        val sourceStart = cursor
        var sourceEnd = cursor
        var closed = false
        while (cursor < text.length) {
            val candidate = text.sourceLine(cursor)
            cursor = candidate.next
            val closing = text.fenceMarker(candidate)
            if (closing != null && closing.char == opening.char && closing.count >= opening.count &&
                (closing.suffixStart until candidate.end).all { text[it] == ' ' || text[it] == '\t' }
            ) {
                closed = true
                break
            }
            sourceEnd = candidate.end
        }
        // A partial last line's newline is still source, not a structural closing separator.
        if (!closed) sourceEnd = cursor
        add(MarkdownSourceBlock.Fence(language, text.substring(sourceStart, sourceEnd), closed))
    }
}
