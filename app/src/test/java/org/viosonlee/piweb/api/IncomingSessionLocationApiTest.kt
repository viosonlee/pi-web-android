package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class IncomingSessionLocationApiTest {
    @Test fun actualScopedHttpReadChecksReturnedSessionAndConservativelyHandlesUnknown() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("Fixture", server.url("/pi/").toString(), "pi_auth=fake")).forMachine("far")
            server.enqueue(MockResponse().setBody("""{"sessionId":"s+1","projectId":"p","workspaceId":"w"}"""))
            assertEquals(IncomingSessionLocation("s+1", "p", "w"), client.locateIncomingSession("s+1"))
            val first = server.takeRequest()
            assertEquals("/pi/api/machines/far/sessions/s%2B1/location", first.requestUrl?.encodedPath)
            assertEquals("pi_auth=fake", first.getHeader("Cookie"))
            server.enqueue(MockResponse().setResponseCode(404))
            assertNull(client.locateIncomingSession("s+1"))
            server.takeRequest()
            server.enqueue(MockResponse().setBody("""{"sessionId":"another","projectId":"p","workspaceId":"w"}"""))
            assertTrue(runCatching { client.locateIncomingSession("s+1") }.exceptionOrNull() is PiWebException)
        }
        Unit
    }

    @Test fun unrelatedRedirectDoesNotBecomeANewLookupDestination() = runBlocking {
        MockWebServer().use { gateway ->
            MockWebServer().use { other ->
                gateway.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/").toString()))
                val client = PiWebClient(ServerProfile("Fixture", gateway.url("/").toString(), "pi_auth=fake"))
                assertTrue(runCatching { client.locateIncomingSession("s") }.exceptionOrNull() is PiWebException)
                assertEquals(1, gateway.requestCount)
                assertEquals(0, other.requestCount)
            }
        }
    }

    @Test fun strictIdentityRejectsTypedMismatches() {
        assertNull(parseIncomingSessionLocation(JSONObject("""{"sessionId":1,"projectId":"p","workspaceId":"w"}"""), "1"))
        assertNull(parseIncomingSessionLocation(JSONObject("""{"sessionId":"1","projectId":"..","workspaceId":"w"}"""), "1"))
    }
}
