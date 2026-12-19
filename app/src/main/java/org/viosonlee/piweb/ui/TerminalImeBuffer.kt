package org.viosonlee.piweb.ui

/** Keeps the IME pre-edit local until it commits. One buffer belongs to one input connection. */
internal class TerminalImeBuffer(private val send: (String) -> Boolean) {
    var pending: String = ""
        private set
    var cursor: Int = 0
        private set
    private var active = true

    fun compose(text: CharSequence, newCursorPosition: Int): Boolean {
        if (!active) return false
        if (text.length > MAX_TEXT) { clear(); return false }
        pending = text.toString()
        val point = if (newCursorPosition > 0) pending.length.toLong() + newCursorPosition - 1 else newCursorPosition.toLong()
        return move(point.coerceIn(0, pending.length.toLong()).toInt())
    }

    fun move(offset: Int): Boolean {
        if (!active) return false
        cursor = offset.coerceIn(0, pending.length)
        if (cursor in 1 until pending.length && pending[cursor].isLowSurrogate() &&
            pending[cursor - 1].isHighSurrogate()) cursor--
        return true
    }

    fun commit(text: CharSequence): Boolean {
        if (!active) return false
        clear()
        if (text.length > MAX_TEXT) return false
        return text.isEmpty() || send(normalizeTerminalInput(text))
    }

    fun finish(enter: Boolean = false): Boolean {
        if (!active) return false
        val text = pending
        clear()
        val packet = normalizeTerminalInput(text) + if (enter) "\r" else ""
        return packet.isEmpty() || send(packet)
    }

    fun delete(before: Int, after: Int, inCodePoints: Boolean): Boolean {
        if (!active || before !in 0..MAX_DELETE || after !in 0..MAX_DELETE) return false
        if (pending.isEmpty()) {
            val packet = "\u007f".repeat(before) + "\u001b[3~".repeat(after)
            return packet.isEmpty() || send(packet)
        }
        var low = cursor
        var high = cursor
        if (inCodePoints) {
            repeat(before) { if (low > 0) low -= if (low > 1 && pending[low - 1].isLowSurrogate() && pending[low - 2].isHighSurrogate()) 2 else 1 }
            repeat(after) { if (high < pending.length) high += if (high + 1 < pending.length && pending[high].isHighSurrogate() && pending[high + 1].isLowSurrogate()) 2 else 1 }
        } else {
            low = (cursor - before).coerceAtLeast(0)
            high = (cursor + after).coerceAtMost(pending.length)
            if (low in 1 until pending.length && pending[low].isLowSurrogate() && pending[low - 1].isHighSurrogate()) low--
            if (high in 1 until pending.length && pending[high].isLowSurrogate() && pending[high - 1].isHighSurrogate()) high++
        }
        pending = pending.removeRange(low, high)
        cursor = low
        return true
    }

    fun cancel() { active = false; clear() }
    private fun clear() { pending = ""; cursor = 0 }

    private companion object {
        const val MAX_DELETE = 64
        const val MAX_TEXT = 192 * 1024
    }
}

internal fun normalizeTerminalInput(text: CharSequence): String =
    text.toString().replace("\r\n", "\r").replace('\n', '\r')
