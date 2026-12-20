package org.viosonlee.piweb.ui

import kotlinx.coroutines.CancellationException

/** A missing, replaced or destroyed WebView provider must not take down the source view. */
internal suspend fun <T> renderMermaidSafely(render: suspend () -> T): T? = try {
    render()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: RuntimeException) {
    null
} catch (_: LinkageError) {
    null
}
