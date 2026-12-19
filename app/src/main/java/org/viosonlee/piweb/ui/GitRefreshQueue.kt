package org.viosonlee.piweb.ui

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

internal data class GitRefreshWork(val status: Boolean, val diff: Boolean, val automatic: Boolean = false)

/** One main-thread consumer. Only the wake signal is conflated, never distinct user requests. */
internal class GitRefreshQueue {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var statusPending = false
    private var diffPending = false
    val hasManualWork: Boolean get() = statusPending || diffPending

    fun requestStatus() { statusPending = true; wake.trySend(Unit) }
    fun requestDiff() { diffPending = true; wake.trySend(Unit) }

    fun onVisible(): GitRefreshWork {
        val requested = consume()
        return GitRefreshWork(status = true, diff = requested?.diff == true, automatic = true)
    }

    suspend fun next(intervalMillis: Long): GitRefreshWork {
        consume()?.let { return it }
        return withTimeoutOrNull(intervalMillis) {
            var work: GitRefreshWork? = null
            while (work == null) {
                wake.receive()
                work = consume()
            }
            work
        } ?: consume() ?: GitRefreshWork(status = true, diff = false, automatic = true)
    }

    private fun consume(): GitRefreshWork? {
        if (!hasManualWork) return null
        val work = GitRefreshWork(statusPending, diffPending)
        statusPending = false
        diffPending = false
        wake.tryReceive()
        return work
    }
}
