package org.viosonlee.piweb

import org.json.JSONObject

/** One instance per socket, called on the main thread in receive order. */
internal class SessionReplay(private val capacity: Int, private val applyEvent: (JSONObject) -> Unit) {
    private val pending = mutableListOf<JSONObject>()
    private var watermark: Long? = null

    fun receive(event: JSONObject): Boolean {
        // These events are never part of a transcript snapshot. The inbox has its own revision.
        when (event.optString("type")) {
            "notifications.inbox", "command.output", "session.name" -> {
                applyEvent(event)
                return true
            }
        }
        val seen = watermark
        if (seen == null) {
            if (pending.size >= capacity) return false
            pending += event
        } else {
            // Upstream passes unstamped events through, including during the initial snapshot.
            val seq = (event.opt("seq") as? Number)?.toLong()
            if (seq != null && seq <= seen) return true
            if (seq != null) watermark = seq
            applyEvent(event)
        }
        return true
    }

    fun join(snapshotSeq: Long) {
        watermark = snapshotSeq
        pending.forEach { receive(it) }
        pending.clear()
    }
}
