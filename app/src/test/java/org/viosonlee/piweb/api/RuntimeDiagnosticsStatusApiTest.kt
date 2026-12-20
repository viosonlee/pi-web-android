package org.viosonlee.piweb.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class RuntimeDiagnosticsStatusApiTest {
    @Test fun installedSourceAndReleaseMetadataStayWithinSelectedGatewayMachine() = runBlocking {
        MockWebServer().use { server ->
            val profile = ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture")
            val client = PiWebClient(profile)
            server.enqueue(MockResponse().setBody(
                """{"packageName":"@jmfederico/pi-web","generatedAt":"2026-12-20T03:00:00Z","components":{
                    "web":{"component":"web","available":true,"installation":{"kind":"docker","dockerMode":"dev"}},
                    "sessiond":{"component":"sessiond","available":false,"installation":{"kind":"future"}}
                },"release":{"checkedAt":"2026-12-20T03:01:02Z","skipped":true},"messages":[]}""",
            ))
            server.enqueue(MockResponse().setBody(
                """{"packageName":"local-test","components":{"web":{"component":"web","installation":{"kind":"npm-global"}}}}""",
            ))
            val remote = client.forMachine("far").serverStatus(refresh = true)
            val local = client.serverStatus()
            assertEquals(ServerInstallKind.DOCKER_DEV, remote.web?.installation)
            assertNull(remote.sessiond?.installation)
            assertEquals("2026-12-20T03:01:02Z", remote.releaseCheckedAt)
            assertTrue(remote.releaseSkipped)
            assertEquals(ServerInstallKind.NPM_GLOBAL, local.web?.installation)
            assertNull(local.releaseCheckedAt)
            assertFalse(local.releaseSkipped)
            val first = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            val second = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("GET", first.method)
            assertEquals("/api/machines/far/pi-web/status?refresh=1", first.path)
            assertEquals("/api/pi-web/status", second.path)
            assertEquals(2, server.requestCount)
        }
    }
}
