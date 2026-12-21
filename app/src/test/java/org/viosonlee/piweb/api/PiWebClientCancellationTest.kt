package org.viosonlee.piweb.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PiWebClientCancellationTest {
    @Test fun cancellationInterruptsAReadWaitingForResponseHeaders() {
        verifyCancellation(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
    }

    @Test fun cancellationInterruptsASlowResponseBody() {
        verifyCancellation(MockResponse().setBody("pending").throttleBody(1, 1, TimeUnit.SECONDS))
    }

    private fun verifyCancellation(pending: MockResponse) = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(pending)
            server.enqueue(MockResponse().setBody("fresh"))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val job = launch { client.rawRequest("GET", "api/pending") }
            try {
                assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
                // This must not wait for the client's 60-second read timeout.
                withTimeout(2_000) { job.cancelAndJoin() }
                assertTrue(job.isCancelled)
                assertEquals("fresh", withTimeout(2_000) { client.rawRequest("GET", "api/fresh") })
            } finally {
                job.cancel()
            }
        }
    }
}
