package org.viosonlee.piweb.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MANIFEST_FAILURE_BACKOFF_MS = 2_000L

/** Per screen/client/renderer. A verified absence and a failed request are not equivalent. */
internal class SourceRendererEligibilityCache(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val lookup: suspend () -> SourceRendererEligibility?,
) {
    private val lock = Mutex()
    private var verified: SourceRendererEligibility? = null
    private var failedAtMs: Long? = null

    suspend fun isEligible(): Boolean = lock.withLock {
        currentCoroutineContext().ensureActive()
        verified?.let { return@withLock it is SourceRendererEligibility.Eligible }
        // Avoid a request per simultaneously composed source block on a failed connection.
        if (failedAtMs?.let { clockMs() - it < MANIFEST_FAILURE_BACKOFF_MS } == true) return@withLock false
        val decision = try {
            lookup()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        when (decision) {
            null, SourceRendererEligibility.RawOnly(SourceRendererUnavailable.UNVERIFIED_MANIFEST) -> {
                failedAtMs = clockMs()
                false
            }
            else -> {
                verified = decision
                failedAtMs = null
                decision is SourceRendererEligibility.Eligible
            }
        }
    }
}
