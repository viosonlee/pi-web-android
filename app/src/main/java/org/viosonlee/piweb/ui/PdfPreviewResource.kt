package org.viosonlee.piweb.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** 描画と解放を同じロックで直列化する。 */
internal class PdfPreviewResource<T : Any>(
    private val value: T,
    private val release: (T) -> Unit,
) {
    private val lock = Any()
    private var closed = false

    fun <R> access(block: (T) -> R): R = synchronized(lock) {
        check(!closed) { "PDF preview is closed" }
        block(value)
    }

    fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            release(value)
        }
    }
}

/** IO からの復帰が取り消されても、取得済み資源を finally で解放する。 */
internal suspend fun <T : Any> withPdfPreviewResource(
    io: CoroutineDispatcher,
    open: suspend () -> PdfPreviewResource<T>,
    use: suspend (PdfPreviewResource<T>) -> Unit,
) {
    var owned: PdfPreviewResource<T>? = null
    try {
        withContext(io) { owned = open() }
        use(checkNotNull(owned))
    } finally {
        owned?.let { resource ->
            withContext(NonCancellable + io) { resource.close() }
        }
    }
}
