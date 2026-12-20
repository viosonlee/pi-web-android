package org.viosonlee.piweb.ui

internal enum class TranscriptTopIntent {
    /** A measured viewport change actually consumed by user scrolling, not merely a touch or layout change. */
    USER_SCROLL,
    /** Explicit Jump to top has settled on the viewport in this same scope. */
    EXPLICIT_TOP,
}

/**
 * Claims at most one automatic older page for a visit to the top area.
 * A claimed visit stays spent even if its read fails or no usable rows are added.
 * Geometry/layout events and manual retries do not call [beforeForIntent].
 */
internal class TranscriptTopHistoryGate(private val thresholdPx: Int) {
    init { require(thresholdPx >= 0) }

    var scope: Long = 0
        private set
    private var initialPositionApplied = false
    private var lastIntentSerial = -1L
    private var visitSpent = false

    /** Invalidate queued input/position callbacks from the previous conversation or branch. */
    fun resetScope(): Long {
        scope++
        initialPositionApplied = false
        lastIntentSerial = -1L
        visitSpent = false
        return scope
    }

    /** Initial snapshot and chosen initial viewport have both been applied; this is not an entry. */
    fun markInitialPositionApplied(scope: Long) {
        if (this.scope == scope) initialPositionApplied = true
    }

    /**
     * Pass measured absolute top distances (including any list header), a
     * proven lower bound greater than the threshold for an outside sample,
     * or null when unknown. Serial numbers belong to one scoped
     * user-input/navigation owner, are nonnegative, and increase in intent order.
     *
     * The caller uses the returned cursor immediately via its existing owned
     * pagination path; a null result never queues a delayed request. A page
     * already in flight, or otherwise unavailable here, spends this visit too.
     */
    fun beforeForIntent(
        scope: Long,
        serial: Long,
        intent: TranscriptTopIntent,
        distanceBeforePx: Int?,
        distanceAfterPx: Int?,
        before: Int?,
        historyReady: Boolean,
        loadingEarlier: Boolean,
    ): Int? {
        if (this.scope != scope || serial <= lastIntentSerial) return null
        lastIntentSerial = serial
        if (!initialPositionApplied) return null
        val prior = distanceBeforePx?.takeIf { it >= 0 } ?: return null
        val current = distanceAfterPx?.takeIf { it >= 0 } ?: return null
        val wasInTop = prior <= thresholdPx
        val inTop = current <= thresholdPx
        if (intent == TranscriptTopIntent.USER_SCROLL) {
            if (wasInTop && !inTop) visitSpent = false
            if (wasInTop || !inTop) return null
        } else if (!inTop) {
            return null
        }

        // Only an actual entry (or an explicit jump arriving from outside)
        // can treat the outside geometry as a new visit. A prepend changing
        // geometry without an intent cannot write this latch or trigger reads.
        if (!wasInTop) visitSpent = false
        if (visitSpent) return null
        visitSpent = true
        return before?.takeIf { it > 0 && historyReady && !loadingEarlier }
    }
}

/**
 * A pure geometry estimate. For row 1 the measured older-history header and its
 * spacing are part of the distance. For later rows, unknown earlier item sizes
 * can only prove an outside lower bound, never an inside position.
 */
internal data class TranscriptTopGeometry(val firstIndex: Int, val firstOffsetPx: Int, val itemSpacingPx: Int) {
    fun estimate(headerHeightPx: Int?, thresholdPx: Int): Int? {
        if (firstIndex < 0 || firstOffsetPx < 0 || itemSpacingPx < 0) return null
        if (firstIndex == 0) return firstOffsetPx
        if (firstIndex == 1 && headerHeightPx != null) {
            return (firstOffsetPx.toLong() + itemSpacingPx + headerHeightPx).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val lowerBound = firstOffsetPx.toLong() + itemSpacingPx.toLong() * firstIndex + (headerHeightPx ?: 0)
        return lowerBound.takeIf { it > thresholdPx }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
    }
}
