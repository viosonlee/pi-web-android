package org.viosonlee.piweb.api

/** Browser policy at v1.202612.4: fast initial recovery, capped backoff for continued failures. */
internal class TerminalReconnectBackoff {
    private var attempt = 0

    fun nextDelayMillis(): Long {
        val delay = DELAYS_MS[attempt]
        if (attempt < DELAYS_MS.lastIndex) attempt++
        return delay
    }

    fun reset() { attempt = 0 }

    private companion object {
        val DELAYS_MS = longArrayOf(250, 500, 1_000, 2_000, 5_000)
    }
}
