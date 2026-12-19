package org.viosonlee.piweb.api

internal data class TerminalGeometry(val cols: Int, val rows: Int) {
    companion object {
        val Unmeasured = TerminalGeometry(100, 30)

        /** 非表示・未計測のレイアウトから PTY のサイズを変更しない。 */
        fun measure(
            widthPx: Int,
            heightPx: Int,
            paddingPx: Int,
            columnPx: Float,
            linePx: Float,
        ): TerminalGeometry? {
            if (!columnPx.isFinite() || !linePx.isFinite() || columnPx <= 0 || linePx <= 0 ||
                paddingPx < 0) return null
            val contentWidth = widthPx.toLong() - paddingPx.toLong() * 2
            val contentHeight = heightPx.toLong() - paddingPx.toLong() * 2
            if (contentWidth <= 0 || contentHeight <= 0) return null
            return TerminalGeometry(
                (contentWidth / columnPx.toDouble()).toInt().coerceIn(1, 240),
                (contentHeight / linePx.toDouble()).toInt().coerceIn(1, 240),
            )
        }
    }
}
