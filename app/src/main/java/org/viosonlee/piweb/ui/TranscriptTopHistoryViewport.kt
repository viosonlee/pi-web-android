package org.viosonlee.piweb.ui

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import org.viosonlee.piweb.api.TranscriptHistoryPage

internal data class TranscriptHistoryHeaderShape(val loading: Boolean, val error: String?)

/** Per-chat UI-thread sampling only. Layout changes can confirm placement but cannot request a page. */
internal class TranscriptTopHistoryViewport(
    private val thresholdPx: Int,
    private val horizontalPaddingPx: Int,
) {
    private val gate = TranscriptTopHistoryGate(thresholdPx)
    private var serial = 0L
    private var placed = false
    private var anchor: AnchorPlacement? = null
    private var measuredHeader: Header? = null
    private var composedHistory: TranscriptHistoryPage? = null
    var explicitTop: Motion? = null
    var userMotion: Motion? = null

    internal data class Sample(
        val page: TranscriptHistoryPage,
        val layoutWidth: Int,
        val headerShape: TranscriptHistoryHeaderShape,
        val geometry: TranscriptTopGeometry,
        val headerHeightPx: Int?,
    )

    internal data class Motion(val scope: Long, val serial: Long, val sample: Sample)

    private data class Header(val shape: TranscriptHistoryHeaderShape, val viewportWidth: Int, val height: Int)
    private data class AnchorPlacement(
        val obsolete: LazyListLayoutInfo,
        val itemCount: Int,
        val index: Int,
    )

    fun reset() {
        gate.resetScope()
        serial = 0L
        measuredHeader = null
        composedHistory = null
        suspendPlacement()
    }

    fun suspendPlacement() {
        placed = false
        anchor = null
        explicitTop = null
        userMotion = null
    }

    fun expectAnchorPlacement(obsolete: LazyListLayoutInfo, itemCount: Int, index: Int) {
        suspendPlacement()
        anchor = AnchorPlacement(obsolete, itemCount, index)
    }

    fun markPlaced() {
        anchor = null
        placed = true
        gate.markInitialPositionApplied(gate.scope)
    }

    fun onHistoryComposed(page: TranscriptHistoryPage?) {
        composedHistory = page
    }

    fun measureHeader(shape: TranscriptHistoryHeaderShape, width: Int, height: Int) {
        if (width > 0 && height > 0) measuredHeader = Header(shape, width + horizontalPaddingPx, height)
    }

    fun sample(
        history: TranscriptHistoryPage,
        layout: LazyListLayoutInfo,
        itemCount: Int,
        firstIndex: Int,
        firstOffsetPx: Int,
        shape: TranscriptHistoryHeaderShape,
    ): Sample? {
        if (history !== composedHistory || history.start <= 0 || layout.totalItemsCount != itemCount ||
            layout.viewportSize.height <= 0 || layout.viewportSize.width <= 0) return null
        if (!placed) {
            val pending = anchor ?: return null
            if (layout === pending.obsolete || pending.itemCount != itemCount ||
                layout.visibleItemsInfo.none { it.index == pending.index }) return null
            markPlaced()
        }
        val visibleHeader = layout.visibleItemsInfo.singleOrNull { it.key == "earlier-history" }?.size
        val measured = measuredHeader?.takeIf { it.shape == shape && it.viewportWidth == layout.viewportSize.width }?.height
        return Sample(history, layout.viewportSize.width, shape,
            TranscriptTopGeometry(firstIndex, firstOffsetPx, layout.mainAxisItemSpacing), visibleHeader ?: measured)
    }

    fun start(sample: Sample?): Motion? = sample?.let { Motion(gate.scope, ++serial, it) }

    fun claim(
        motion: Motion?,
        after: Sample?,
        cause: TranscriptTopIntent,
        historyReady: Boolean,
        busy: Boolean,
        consumedY: Float? = null,
    ): Int? {
        val prior = motion?.sample ?: return null
        val now = after ?: return null
        if (prior.page !== now.page || prior.headerShape != now.headerShape || prior.layoutWidth != now.layoutWidth) return null
        val header = prior.headerHeightPx ?: now.headerHeightPx
        val from = prior.geometry.estimate(header, thresholdPx) ?: return null
        val to = now.geometry.estimate(now.headerHeightPx ?: header, thresholdPx) ?: return null
        if (cause == TranscriptTopIntent.USER_SCROLL &&
            (consumedY == null || !consumedY.isFinite() || (from - to).toFloat() * consumedY <= 0f)) return null

        return gate.beforeForIntent(motion.scope, motion.serial, cause, from, to, now.page.start, historyReady, busy)
    }
}
