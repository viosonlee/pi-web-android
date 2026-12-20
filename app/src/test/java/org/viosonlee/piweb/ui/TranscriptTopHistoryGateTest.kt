package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.ui.TranscriptTopIntent.EXPLICIT_TOP
import org.viosonlee.piweb.ui.TranscriptTopIntent.USER_SCROLL

class TranscriptTopHistoryGateTest {
    private val gate = TranscriptTopHistoryGate(thresholdPx = 64)
    private val scope = gate.scope

    private fun sample(
        serial: Long,
        prior: Int?,
        current: Int?,
        cause: TranscriptTopIntent = USER_SCROLL,
        before: Int? = 100,
        ready: Boolean = true,
        busy: Boolean = false,
        scoped: Long = scope,
    ): Int? = gate.beforeForIntent(scoped, serial, cause, prior, current, before, ready, busy)

    @Test fun initialUnpositionedSamplesNeverQueueAnAutomaticPage() {
        assertNull(sample(1, 90, 2))
        assertNull(sample(2, 0, 0, EXPLICIT_TOP))
        gate.markInitialPositionApplied(scope)
        assertNull(sample(2, 0, 0, EXPLICIT_TOP)) // stale completion of an early gesture
        assertNull(sample(3, 0, 3)) // initial inside geometry is not a user entry
        assertEquals(100, sample(4, 0, 0, EXPLICIT_TOP))
    }

    @Test fun onlyARealOutsideToInsideCrossingTriggersOnceAtInclusiveThreshold() {
        gate.markInitialPositionApplied(scope)
        assertNull(sample(1, 100, 65))
        assertEquals(100, sample(2, 65, 64))
        assertNull(sample(2, 65, 64)) // duplicate callback
        assertNull(sample(3, 64, 60))
        assertNull(sample(4, 60, 0, EXPLICIT_TOP))
        assertNull(sample(5, 60, 65))
        assertEquals(80, sample(6, 65, 64, before = 80))
    }

    @Test fun aNewGenuineReturnAfterACompensatedPrependMayReadOneMore() {
        gate.markInitialPositionApplied(scope)
        assertEquals(100, sample(1, 120, 0, EXPLICIT_TOP))
        // No callback is supplied merely for the layout produced by the page,
        // a live delta, or CPU reschedule while the viewport remains unchanged.
        assertNull(sample(2, 220, 170, before = 80))
        assertEquals(80, sample(3, 170, 64, before = 80))
        assertNull(sample(4, 64, 0, EXPLICIT_TOP, before = 60))
    }

    @Test fun inFlightAndUnavailableHistoryDoNotQueueDeferredAutomaticRetry() {
        gate.markInitialPositionApplied(scope)
        assertNull(sample(1, 170, 64, busy = true))
        assertNull(sample(2, 64, 0, EXPLICIT_TOP, before = 80))
        assertNull(sample(3, 0, 150))
        assertNull(sample(4, 150, 0, EXPLICIT_TOP, ready = false))
        assertNull(sample(5, 0, 0, EXPLICIT_TOP, before = 80))
    }

    @Test fun failedOrNoProgressPageStaysSpentWhileManualRetryRemainsSeparate() {
        gate.markInitialPositionApplied(scope)
        assertEquals(100, sample(1, 200, 0, EXPLICIT_TOP))
        // Failure/manual retry and a page returning no new visible rows are not user movement.
        assertNull(sample(2, 0, 0, EXPLICIT_TOP, before = 100))
        assertNull(sample(3, 0, 0, USER_SCROLL, before = 100))
        assertNull(sample(4, 0, 100))
        assertEquals(100, sample(5, 100, 64, before = 100))
    }

    @Test fun invalidMeasurementsAndMissingOrZeroCursorNeverDispatch() {
        gate.markInitialPositionApplied(scope)
        assertNull(sample(1, null, 0, EXPLICIT_TOP))
        assertNull(sample(2, 120, null, EXPLICIT_TOP))
        assertNull(sample(3, 120, -1, EXPLICIT_TOP))
        assertNull(sample(4, 120, 65, EXPLICIT_TOP))
        assertNull(sample(5, 120, 0, EXPLICIT_TOP, before = null))
        assertNull(sample(6, 120, 0, EXPLICIT_TOP, before = 0))
    }

    @Test fun scopeChangeRejectsOldEventsAndNeedsItsOwnPositionApplied() {
        gate.markInitialPositionApplied(scope)
        assertEquals(100, sample(3, 70, 0))
        val next = gate.resetScope()
        gate.markInitialPositionApplied(scope)
        assertNull(sample(1, 70, 0, scoped = next))
        gate.markInitialPositionApplied(next)
        assertNull(sample(4, 70, 0, scoped = scope))
        assertEquals(50, sample(2, 70, 0, before = 50, scoped = next))
        assertNull(sample(1, 90, 0, scoped = next))
    }
}
