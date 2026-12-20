package org.viosonlee.piweb.ui

internal sealed interface RestoreViewportAction {
    data object Wait : RestoreViewportAction
    data object Release : RestoreViewportAction
    data object PlaceBottom : RestoreViewportAction
    data class PlaceAnchor(val rowIndex: Int, val offsetUnits: Int) : RestoreViewportAction
    data class ReadBefore(val cursor: Int) : RestoreViewportAction
}

/** One real screen entry, owned by the verified scope. Call only on the screen owner thread. */
internal class TranscriptBookmarkRestore {
    private enum class Stage { Reading, Seeking, Page, Placement, Ready, Suppressed }
    private var stage = Stage.Reading
    private var bookmark: ReadingBookmark? = null
    private var pendingCursor: Int? = null
    private var lastCursor: Int? = null
    val active: Boolean get() = stage == Stage.Reading || stage == Stage.Seeking ||
        stage == Stage.Page || stage == Stage.Placement
    val maySave: Boolean get() = stage == Stage.Ready
    val restoreCursor: Int? get() = pendingCursor

    fun loaded(mark: ReadingBookmark?, available: Boolean) {
        if (stage != Stage.Reading) return
        if (!available) {
            stage = Stage.Suppressed
        } else if (mark == null) {
            stage = Stage.Ready
        } else {
            bookmark = mark
            stage = Stage.Seeking
        }
    }

    /** Only a layout for the latest verified snapshot may supply layoutReady or a match. */
    fun next(layoutReady: Boolean, match: BookmarkAnchorMatch, before: Int?): RestoreViewportAction {
        if (!active) return RestoreViewportAction.Release
        if (stage == Stage.Reading) return RestoreViewportAction.Wait
        if (stage != Stage.Seeking || !layoutReady) return RestoreViewportAction.Wait
        return when (val mark = bookmark) {
            ReadingBookmark.Bottom -> {
                stage = Stage.Placement
                RestoreViewportAction.PlaceBottom
            }
            is ReadingBookmark.Anchor -> when (match) {
                is BookmarkAnchorMatch.Found -> {
                    stage = Stage.Placement
                    RestoreViewportAction.PlaceAnchor(match.rowIndex, mark.offsetUnits)
                }
                BookmarkAnchorMatch.Ambiguous -> {
                    stop()
                    RestoreViewportAction.Release
                }
                BookmarkAnchorMatch.Missing -> {
                    if (before == null || before <= 0 ||
                        lastCursor?.let { before >= it } == true) {
                        stop()
                        RestoreViewportAction.Release
                    } else {
                        lastCursor = before
                        pendingCursor = before
                        stage = Stage.Page
                        RestoreViewportAction.ReadBefore(before)
                    }
                }
            }
            null -> RestoreViewportAction.Release
        }
    }

    fun pageFinished(cursor: Int, acceptedStart: Int?) {
        if (stage != Stage.Page || pendingCursor != cursor) return
        pendingCursor = null
        if (acceptedStart == null || acceptedStart < 0 || acceptedStart >= cursor) stop()
        else stage = Stage.Seeking
    }

    fun placementFinished(exactVisiblePlacement: Boolean) {
        if (stage != Stage.Placement) return
        if (exactVisiblePlacement) stage = Stage.Ready else stop()
    }

    fun invalidate() {
        if (active) stop()
    }

    /** Call only after the intended user interaction moves or explicitly places the viewport. */
    fun userPositionApplied() {
        pendingCursor = null
        bookmark = null
        stage = Stage.Ready
    }

    private fun stop() {
        pendingCursor = null
        stage = Stage.Suppressed
    }
}
