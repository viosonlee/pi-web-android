package org.viosonlee.piweb.ui

/*
 * Kotlin port of pi-web-plugins/mermaid/mermaidSyntax.ts at PI WEB v1.202612.4
 * (57a48a4b2373682e8ab6f5a01332abaefe7752fb). MIT license follows the pinned package.
 * This is a lexical presentation aid: no diagram provider, JS runtime, or input validation.
 */
internal enum class MermaidTokenKind { KEYWORD, LITERAL, COMMENT, META, STRING, PUNCTUATION, NUMBER, OPERATOR }
internal data class MermaidToken(val from: Int, val to: Int, val kind: MermaidTokenKind)

private val mermaidHeaders = setOf(
    "flowchart", "graph", "sequenceDiagram", "classDiagram", "stateDiagram", "stateDiagram-v2",
    "erDiagram", "gantt", "pie", "journey", "gitGraph", "mindmap", "timeline", "quadrantChart",
    "requirementDiagram", "C4Context", "C4Container", "C4Component", "C4Dynamic", "C4Deployment",
    "xychart-beta", "block-beta", "packet-beta", "architecture-beta", "kanban", "sankey-beta", "zenuml",
)
private val mermaidKeywords = setOf(
    "subgraph", "end", "direction", "style", "classDef", "class", "click", "linkStyle",
    "participant", "actor", "as", "activate", "deactivate", "autonumber", "Note", "note",
    "over", "left", "right", "of", "loop", "alt", "else", "opt", "par", "and", "rect",
    "critical", "option", "break", "create", "destroy", "box", "links", "properties",
    "title", "accTitle", "accDescr", "section", "dateFormat", "axisFormat", "excludes",
    "includes", "todayMarker", "state", "hide", "namespace", "annotation",
    "commit", "branch", "checkout", "switch", "merge", "cherry-pick", "reset", "tag",
    "showData", "strict", "callback", "link", "cssClass",
)
private val directions = setOf("TB", "TD", "BT", "RL", "LR")
private val number = Regex("\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")
private val operator = Regex("(?:[<|o*x}]{0,2}(?:-\\.+-|-+|={2,}|\\.{2})(?:\\|[>|]|>>?|[ox*)])?|:::{0,1}|[+=<>~])")

private fun Char.isMermaidLetter(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this == '_'
private fun Char.isMermaidWordChar(): Boolean = isMermaidLetter() || this in '0'..'9'

// Equivalent to the Web lexer's ASCII identifier grammar; avoid recursive JVM regex matches
// for long hyphen-separated node names, and allow cancellation anywhere in the token.
private fun mermaidWordEnd(text: String, start: Int, checkCancelled: () -> Unit): Int {
    if (!text[start].isMermaidLetter()) return start
    var end = start + 1
    while (end < text.length) {
        checkCancelled()
        if (text[end].isMermaidWordChar()) end++
        else if (text[end] == '-' && text.getOrNull(end + 1)?.isMermaidWordChar() == true) end += 2
        else break
    }
    return end
}

internal fun scanMermaidSource(text: String, checkCancelled: () -> Unit = {}): List<MermaidToken> {
    checkCancelled()
    if (text.length > 100_000) return emptyList()
    val tokens = mutableListOf<MermaidToken>()
    var diagram = ""
    var lineStart = true
    var cursor = 0
    fun emit(from: Int, to: Int, kind: MermaidTokenKind) {
        if (tokens.size < MAX_HIGHLIGHT_SPANS) tokens += MermaidToken(from, to, kind)
    }
    fun lineEnd(i: Int) = text[i] == '\r' || text[i] == '\n'
    fun quoteEnd(from: Int): Int {
        val quote = text[from]
        var end = from + 1
        while (end < text.length && !lineEnd(end)) {
            checkCancelled()
            if (text[end] == quote) return end + 1
            if (text[end] == '\\' && end + 1 < text.length && !lineEnd(end + 1)) end++
            end++
        }
        return end
    }
    fun closing(char: Char) = when (char) { '[' -> ']'; '(' -> ')'; '{' -> '}'; else -> '|' }

    // The rest remains ordinary source when the shared mobile coloring budget is exhausted.
    while (cursor < text.length && tokens.size < MAX_HIGHLIGHT_SPANS) {
        checkCancelled()
        val from = cursor
        val char = text[cursor]
        if (char.isWhitespace() || char == '\uFEFF') {
            if (lineEnd(cursor)) lineStart = true
            cursor++
            continue
        }
        if (text.startsWith("%%", cursor)) {
            val directive = text.startsWith("%%{", cursor)
            if (directive) {
                val close = text.indexOf("}%%", cursor + 3)
                cursor = if (close < 0) text.length else close + 3
            } else while (cursor < text.length && !lineEnd(cursor)) {
                checkCancelled()
                cursor++
            }
            emit(from, cursor, if (directive) MermaidTokenKind.META else MermaidTokenKind.COMMENT)
            continue
        }
        if (char == '"' || char == '\'') {
            cursor = quoteEnd(cursor)
            emit(from, cursor, MermaidTokenKind.STRING)
        } else if ((diagram == "flowchart" || diagram == "graph") && char in "[({|") {
            val closers = ArrayDeque<Char>()
            closers.addLast(closing(char))
            cursor++
            while (cursor < text.length && !lineEnd(cursor) && closers.isNotEmpty()) {
                checkCancelled()
                val current = text[cursor]
                if (current == '"' || current == '\'') cursor = quoteEnd(cursor)
                else {
                    if (current == closers.last()) closers.removeLast()
                    else if (char != '|' && current in "[({") closers.addLast(closing(current))
                    cursor++
                }
            }
            emit(from, cursor, MermaidTokenKind.STRING)
        } else if (diagram == "sequenceDiagram" && char == ':') {
            cursor++
            emit(from, cursor, MermaidTokenKind.PUNCTUATION)
            val start = cursor
            while (cursor < text.length && !lineEnd(cursor)) {
                checkCancelled()
                cursor++
            }
            if (cursor > start) emit(start, cursor, MermaidTokenKind.STRING)
        } else {
            val operation = operator.matchAt(text, cursor)?.value
            val identifierEnd = if (operation == null) mermaidWordEnd(text, cursor, checkCancelled) else cursor
            val identifier = if (identifierEnd > cursor) text.substring(cursor, identifierEnd) else null
            val numeric = if (operation == null && identifier == null) number.matchAt(text, cursor)?.value else null
            when {
                identifier != null -> {
                    cursor += identifier.length
                    when {
                        lineStart && identifier in mermaidHeaders -> {
                            diagram = identifier
                            emit(from, cursor, MermaidTokenKind.KEYWORD)
                        }
                        identifier in directions -> emit(from, cursor, MermaidTokenKind.LITERAL)
                        identifier in mermaidKeywords -> emit(from, cursor, MermaidTokenKind.KEYWORD)
                    }
                }
                operation != null || numeric != null -> {
                    cursor += (numeric ?: checkNotNull(operation)).length
                    emit(from, cursor, if (numeric != null) MermaidTokenKind.NUMBER else MermaidTokenKind.OPERATOR)
                }
                else -> {
                    cursor++
                    if (char in "[](){}:;,.|") emit(from, cursor, MermaidTokenKind.PUNCTUATION)
                }
            }
        }
        lineStart = false
    }
    checkCancelled()
    return tokens
}
