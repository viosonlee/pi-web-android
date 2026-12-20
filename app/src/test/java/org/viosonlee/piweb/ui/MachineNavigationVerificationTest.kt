package org.viosonlee.piweb.ui

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile

class MachineNavigationVerificationTest {
    private val hint = MachineNavigationSelection("remote", "p", "w", NavigationLanding.Chat, "s")

    @Test fun anOldHintCannotCrossMachinesOrChooseAnAmbiguousWorkspace() = runBlocking {
        MockWebServer().use { server ->
            val gateway = PiWebClient(ServerProfile("Fixture", server.url("/").toString(), "pi_auth=fixture"))
            assertEquals(MachineNavigationVerification.Missing, gateway.verifyMachineNavigation(hint))
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""[{"id":"p","name":"P","path":"/repo"}]"""))
            server.enqueue(MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/first","isMain":true},{"id":"w","projectId":"p","path":"/second","isMain":false}]}"""))
            assertEquals(MachineNavigationVerification.Missing, gateway.forMachine("remote").verifyMachineNavigation(hint))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun verifiesTheCurrentArchiveStateOrFallsBackOnlyToTheVerifiedWorkspace() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("Fixture", server.url("/").toString(), "pi_auth=fixture")).forMachine("remote")
            fun topology() {
                server.enqueue(MockResponse().setBody("""[{"id":"p","name":"correct project","path":"/repo"}]"""))
                server.enqueue(MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/changed-directory","isMain":true}]}"""))
            }
            topology()
            server.enqueue(MockResponse().setBody("""[{"id":"s","cwd":"/changed-directory","archived":true}]"""))
            val result = client.verifyMachineNavigation(hint) as MachineNavigationVerification.Verified
            assertEquals(NavigationLanding.Chat, result.landing)
            assertEquals(true, result.session?.archived)
            repeat(2) { server.takeRequest() }
            assertEquals("/changed-directory", server.takeRequest().requestUrl?.queryParameter("cwd"))
            topology()
            server.enqueue(MockResponse().setBody("""[{"id":"s","cwd":"/other-directory"}]"""))
            val moved = client.verifyMachineNavigation(hint) as MachineNavigationVerification.Verified
            assertEquals(NavigationLanding.Sessions, moved.landing)
            assertNull(moved.session)
        }
    }
}
