package org.viosonlee.piweb

import androidx.compose.ui.test.ComposeTimeoutException
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/** Local fixtures only. Never records headers, query values or request bodies. */
internal class ChatStartupTestTrace {
    private val start = System.nanoTime()
    private val events = CopyOnWriteArrayList<String>()

    fun mark(event: String) {
        if (events.size < 24) events += "${(System.nanoTime() - start) / 1_000_000}ms $event"
    }

    fun request(request: RecordedRequest) {
        mark("${request.method} ${request.requestUrl?.pathSegments?.lastOrNull().orEmpty()}")
    }

    fun await(semantics: () -> String, block: () -> Unit) =
        diagnose("Chat startup", "Initial Compose nodes", semantics, block)

    fun diagnose(phase: String, detailsLabel: String, details: () -> String, block: () -> Unit) {
        try {
            block()
        } catch (e: ComposeTimeoutException) {
            throw failure(phase, detailsLabel, details, e)
        } catch (e: AssertionError) {
            throw failure(phase, detailsLabel, details, e)
        }
    }

    private fun failure(phase: String, label: String, details: () -> String, cause: Throwable): AssertionError {
        val snapshot = runCatching(details).getOrDefault("<semantics unavailable>")
        return AssertionError("$phase trace: ${events.joinToString(" | ")}\n" +
            "$label:\n${snapshot.take(6_000)}", cause)
    }
}
