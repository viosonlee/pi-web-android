package org.viosonlee.piweb.ui

internal const val MAX_HIGHLIGHT_SOURCE_UNITS = 100_000
internal const val MAX_HIGHLIGHT_PAYLOAD_UNITS = 256 * 1024
internal const val MAX_HIGHLIGHT_SPANS = 8_192

internal enum class SyntaxStyleKind(val wire: String) {
    KEYWORD("keyword"), LITERAL("literal"), NUMBER("number"), STRING("string"),
    COMMENT("comment"), TITLE("title"), TYPE("type"), BUILTIN("built_in"),
    META("meta"), VARIABLE("variable"), ATTRIBUTE("attribute"), REGEXP("regexp"),
    OPERATOR("operator"), TAG("tag"), PROPERTY("property"), SYMBOL("symbol"),
    SECTION("section"), ADDITION("addition"), DELETION("deletion"),
}
internal data class SyntaxStyleSpan(val start: Int, val end: Int, val kind: SyntaxStyleKind)
private val styleKinds = SyntaxStyleKind.entries.associateBy(SyntaxStyleKind::wire)

/** Invalid results fall back to raw; a valid empty result is distinct. */
internal fun decodeSyntaxStyles(source: String, payload: String): List<SyntaxStyleSpan>? {
    if (source.length > MAX_HIGHLIGHT_SOURCE_UNITS || payload.length > MAX_HIGHLIGHT_PAYLOAD_UNITS) return null
    return try { SyntaxStyleReader(payload).read(source) } catch (_: IllegalArgumentException) { null }
}

/** Strict bounded subset of JSON: [[integer,integer,"allowlisted_kind"],...]. */
private class SyntaxStyleReader(private val payload: String) {
    private var position = 0

    fun read(source: String): List<SyntaxStyleSpan> {
        expect('[')
        val spans = ArrayList<SyntaxStyleSpan>()
        var lastEnd = 0
        if (!take(']')) {
            do {
                require(spans.size < MAX_HIGHLIGHT_SPANS)
                expect('[')
                val start = readIndex()
                expect(',')
                val end = readIndex()
                expect(',')
                val kind = readKind()
                expect(']')
                require(start >= lastEnd && end > start && end <= source.length)
                require(!splitsSurrogate(source, start) && !splitsSurrogate(source, end))
                spans.add(SyntaxStyleSpan(start, end, kind))
                lastEnd = end
            } while (take(','))
            expect(']')
        }
        skipWhitespace()
        require(position == payload.length)
        return spans
    }

    private fun splitsSurrogate(source: String, index: Int): Boolean =
        index > 0 && index < source.length && Character.isHighSurrogate(source[index - 1]) &&
            Character.isLowSurrogate(source[index])

    private fun readIndex(): Int {
        skipWhitespace()
        if (payload.getOrNull(position) == '0') {
            position++
            return 0
        }
        require(payload.getOrNull(position)?.let { it in '1'..'9' } == true)
        var number = 0
        while (position < payload.length && payload[position] in '0'..'9') {
            number = number * 10 + (payload[position++] - '0')
            require(number <= MAX_HIGHLIGHT_SOURCE_UNITS)
        }
        return number
    }

    private fun readKind(): SyntaxStyleKind {
        expect('"')
        val start = position
        while (position < payload.length && (payload[position] in 'a'..'z' || payload[position] == '_')) {
            position++
            require(position - start <= 16)
        }
        require(payload.getOrNull(position) == '"')
        val end = position++
        return requireNotNull(styleKinds[payload.substring(start, end)])
    }

    private fun take(value: Char): Boolean {
        skipWhitespace()
        if (payload.getOrNull(position) != value) return false
        position++
        return true
    }

    private fun expect(value: Char) { require(take(value)) }

    private fun skipWhitespace() {
        while (position < payload.length) {
            when (payload[position]) {
                ' ', '\t', '\r', '\n' -> position++
                else -> return
            }
        }
    }
}
