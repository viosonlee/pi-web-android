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

    fun await(semantics: () -> String, block: () -> Unit) {
        try {
            block()
        } catch (e: ComposeTimeoutException) {
            val tree = runCatching(semantics).getOrDefault("<semantics unavailable>")
            throw AssertionError("Chat startup trace: ${events.joinToString(" | ")}\n" +
                "Initial Compose nodes:\n${tree.take(6_000)}", e)
        }
    }
}
