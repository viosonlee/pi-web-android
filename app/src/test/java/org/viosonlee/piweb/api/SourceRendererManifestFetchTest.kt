package org.viosonlee.piweb.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.SourceRenderer.HIGHLIGHT
import org.viosonlee.piweb.api.SourceRenderer.MERMAID
import org.viosonlee.piweb.api.SourceRendererEligibility.Eligible
import org.viosonlee.piweb.api.SourceRendererEligibility.RawOnly
import org.viosonlee.piweb.api.SourceRendererOrigin.GATEWAY
import org.viosonlee.piweb.api.SourceRendererOrigin.SELECTED_MACHINE
import org.viosonlee.piweb.api.SourceRendererUnavailable.NOT_PUBLISHED
import org.viosonlee.piweb.api.SourceRendererUnavailable.UNVERIFIED_MANIFEST

class SourceRendererManifestFetchTest {
    @Test fun localChecksGatewayOnceAndDoesNotFollowOpaqueModuleReferences() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(manifest(plugin("code-highlight", module = "/not-a-manifest")))
            val values = client(server).sourceRendererAvailability()

            assertEquals(Eligible(GATEWAY), values[HIGHLIGHT])
            assertEquals(RawOnly(NOT_PUBLISHED), values[MERMAID])
            assertEquals(1, server.requestCount)
            val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("GET", request.method)
            assertEquals("/gate/pi-web-plugins/manifest.json", request.path)
            assertEquals("pi_auth=fixture", request.getHeader("Cookie"))
        }
    }

    @Test fun remoteUsesOnlyItsGatewayAndEncodedMachineAndDoesNotReuseAnEarlierMachine() = runBlocking {
        MockWebServer().use { server ->
            val gatewayPath = "/gate/pi-web-plugins/manifest.json"
            val remotePath = "/gate/api/machines/far%20%2F%20one/pi-web-plugins/manifest.json"
            val nextPath = "/gate/api/machines/far%20two/pi-web-plugins/manifest.json"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.path) {
                    gatewayPath -> manifest(plugin("code-highlight"))
                    remotePath -> manifest(plugin("mermaid", machineSpecific = true))
                    nextPath -> manifest()
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = client(server)
            val selected = gateway.forMachine("far / one").sourceRendererAvailability()
            val next = gateway.forMachine("far two").sourceRendererAvailability()
            assertEquals(Eligible(GATEWAY), selected[HIGHLIGHT])
            assertEquals(Eligible(SELECTED_MACHINE), selected[MERMAID])
            assertEquals(Eligible(GATEWAY), next[HIGHLIGHT])
            assertEquals(RawOnly(NOT_PUBLISHED), next[MERMAID])
            assertEquals(4, server.requestCount)
            val requests = List(4) { requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            assertEquals(listOf(gatewayPath, gatewayPath, remotePath, nextPath).sorted(), requests.mapNotNull { it.path }.sorted())
            assertTrue(requests.all { it.method == "GET" && it.getHeader("Cookie") == "pi_auth=fixture" })
        }
    }

    @Test fun invalidRemoteAndRedirectFailClosedWithoutProbingOtherUrls() = runBlocking {
        MockWebServer().use { server ->
            val gatewayPath = "/gate/pi-web-plugins/manifest.json"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.path) {
                    gatewayPath -> manifest(plugin("code-highlight"))
                    "/gate/api/machines/redirected/pi-web-plugins/manifest.json" ->
                        MockResponse().setResponseCode(302).setHeader("Location", server.url("/must-not-hit"))
                    "/gate/api/machines/invalid/pi-web-plugins/manifest.json" ->
                        MockResponse().setBody("""{"terminalMode":"recovery-disabled","lifecycleVersion":2}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = client(server)
            for (machine in listOf("redirected", "invalid")) {
                val availability = gateway.forMachine(machine).sourceRendererAvailability()
                assertTrue(availability.values.all { it == RawOnly(UNVERIFIED_MANIFEST) })
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun oversizedMalformedAndTrailingDataCannotEnableRenderer() = runBlocking {
        MockWebServer().use { server ->
            val valid = manifestBody(plugin("code-highlight"))
            for (body in listOf(" ".repeat(512 * 1024) + valid, "{unclosed", "$valid trailing")) {
                server.enqueue(MockResponse().setBody(body))
                val availability = client(server).sourceRendererAvailability()
                assertTrue(availability.values.all { it == RawOnly(UNVERIFIED_MANIFEST) })
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun cancellationDoesNotTurnIntoAnAvailabilityResult() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val pending = async { client(server).sourceRendererAvailability() }
            try {
                assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(3, TimeUnit.SECONDS) })
                pending.cancelAndJoin()
                assertTrue(pending.isCancelled)
                assertEquals(1, server.requestCount)
            } finally {
                pending.cancelAndJoin()
            }
        }
    }

    private fun client(server: MockWebServer) =
        PiWebClient(ServerProfile("fixture", server.url("/gate/").toString(), "pi_auth=fixture"))

    private fun manifest(vararg plugins: String) = MockResponse().setBody(manifestBody(*plugins))

    private fun manifestBody(vararg plugins: String) =
        """{"lifecycleVersion":2,"terminalMode":"recovery-disabled","plugins":[${plugins.joinToString(",")}]}"""

    private fun plugin(id: String, machineSpecific: Boolean = false, module: String = "/still-not-an-endpoint") =
        """{"id":"$id","machineSpecific":$machineSpecific,"source":"bundled","scope":"bundled","moduleUrl":"$module"}"""
}
