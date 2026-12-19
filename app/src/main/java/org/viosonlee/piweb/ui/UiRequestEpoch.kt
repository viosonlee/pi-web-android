package org.viosonlee.piweb.ui

/** Main スレッド専用。非同期結果を適用する直前に、現在の操作かを判定する。 */
internal class UiRequestEpoch {
    private var generation = 0L

    fun advance(): Long = ++generation

    fun current(token: Long): Boolean = token == generation

    fun token(): Long = generation

    fun invalidate(token: Long) {
        if (current(token)) advance()
    }
}
