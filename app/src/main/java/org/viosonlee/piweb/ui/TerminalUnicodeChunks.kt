package org.viosonlee.piweb.ui

/** A JSON WebSocket frame can end between the two UTF-16 units of a supplementary character. */
internal class TerminalUnicodeChunks {
    private var pending: Char? = null
    private var pendingReplay = false

    fun reset() { pending = null; pendingReplay = false }

    fun decode(text: String, replay: Boolean, endOfReplay: Boolean): String {
        if (text.isEmpty() && !endOfReplay) return ""
        val prefix = pending
        pending = null
        val output = StringBuilder(text.length + 1)
        var i = 0
        if (prefix != null) {
            if (pendingReplay == replay && text.firstOrNull()?.isLowSurrogate() == true) {
                output.append(prefix).append(text[0])
                i = 1
            } else output.append('\uFFFD')
        }
        while (i < text.length) {
            val c = text[i++]
            when {
                c.isHighSurrogate() && i < text.length && text[i].isLowSurrogate() ->
                    output.append(c).append(text[i++])
                c.isHighSurrogate() && i == text.length && !endOfReplay -> {
                    pending = c
                    pendingReplay = replay
                }
                c.isSurrogate() -> output.append('\uFFFD')
                else -> output.append(c)
            }
        }
        return output.toString()
    }
}
