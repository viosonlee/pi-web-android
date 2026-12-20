package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceRemovalTest {
    private val machine = "machine / east"
    private val project = "project one"
    private val target = "linked / view"
    private val path = "/work/linked path"

    private fun workspace() = JSONObject()
        .put("id", target).put("projectId", project).put("path", path).put("label", "Linked view")
        .put("isMain", false)
        .put("provider", JSONObject().put("pluginId", "pi-web.git")
            .put("capabilities", JSONObject().put("remove", true)))
        .put("removal", JSONObject().put("actionLabel", "Remove linked view")
            .put("confirmation", "Remove this linked view?").put("precondition", "v1.exact"))

    private fun offer() = requireNotNull(parseWorkspaceRemovalOffer(workspace(), machine, project))

    private fun response(status: String = "running", workspacePath: String = path): JSONObject = JSONObject()
        .put("id", "run-1").put("origin", "core").put("projectId", project).put("workspaceId", "main")
        .put("terminalId", "terminal-1").put("status", status)
        .put("metadata", JSONObject().put("pi.operation", "workspace.delete")
            .put("target.workspaceId", target).put("target.workspacePath", workspacePath))

    private fun MockWebServer.gateway() =
        PiWebClient(ServerProfile("test", url("/").toString(), "pi_auth=fixture")).forMachine(machine)

    @Test fun onlyExactEligibleOfferProducesConfirmation() {
        assertEquals(path, offer().path)
        assertNull(parseWorkspaceRemovalOffer(workspace().put("isMain", true), machine, project))
        assertNull(parseWorkspaceRemovalOffer(workspace().put("isMain", "false"), machine, project))
        assertNull(parseWorkspaceRemovalOffer(workspace(), machine, "other"))
        val noProviderPermission = workspace()
        noProviderPermission.getJSONObject("provider").getJSONObject("capabilities").put("remove", false)
        assertNull(parseWorkspaceRemovalOffer(noProviderPermission, machine, project))
        val missingToken = workspace()
        missingToken.getJSONObject("removal").remove("precondition")
        assertNull(parseWorkspaceRemovalOffer(missingToken, machine, project))
        val longToken = workspace()
        longToken.getJSONObject("removal").put("precondition", "x".repeat(257))
        assertNull(parseWorkspaceRemovalOffer(longToken, machine, project))
    }

    @Test fun receiptBindsTargetWhileExecutionMayBeInMainWorkspace() {
        val expected = offer()
        assertEquals(WorkspaceRemovalStatus.QUEUED, parseWorkspaceRemovalRun(response("queued"), expected)?.status)
        assertEquals(WorkspaceRemovalStatus.RUNNING, parseWorkspaceRemovalRun(response(), expected)?.status)
        assertEquals(WorkspaceRemovalStatus.SUCCEEDED, parseWorkspaceRemovalRun(response("succeeded"), expected)?.status)
        assertEquals(WorkspaceRemovalStatus.FAILED, parseWorkspaceRemovalRun(response("failed"), expected)?.status)
        assertNull(parseWorkspaceRemovalRun(response(workspacePath = "/another"), expected))
        assertNull(parseWorkspaceRemovalRun(response().put("projectId", "another"), expected))
        assertNull(parseWorkspaceRemovalRun(response().put("scope", "maintenance"), expected))
        assertNull(parseWorkspaceRemovalRun(response("deleted"), expected))
    }

    @Test fun remoteDeleteCarriesOnlyTheOpaquePreconditionAndReturnsRun() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(response().toString()))
            val result = server.gateway().submitWorkspaceRemoval(offer()) as WorkspaceRemovalResult.Run
            assertEquals("run-1", result.run.id)
            assertEquals(WorkspaceRemovalStatus.RUNNING, result.run.status)
            val request = server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/machines/machine%20%2F%20east/projects/project%20one/workspaces/linked%20%2F%20view", request.path)
            assertEquals("pi_auth=fixture", request.getHeader("Cookie"))
            val body = JSONObject(request.body.readUtf8())
            assertEquals(setOf("precondition"), body.keys().asSequence().toSet())
            assertEquals("v1.exact", body.getString("precondition"))
        }
    }

    @Test fun conflictAndInvalidReceiptRequireNewReviewWithoutRetry() = runBlocking {
        MockWebServer().use { server ->
            val client = server.gateway()
            assertTrue(client.forMachine("wrong").submitWorkspaceRemoval(offer()) is WorkspaceRemovalResult.NeedsRefresh)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"stale"}"""))
            val stale = client.submitWorkspaceRemoval(offer()) as WorkspaceRemovalResult.NeedsRefresh
            assertTrue(stale.reason.contains("重新确认"))
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setBody(response(workspacePath = "/wrong").toString()))
            val unknown = client.submitWorkspaceRemoval(offer()) as WorkspaceRemovalResult.NeedsRefresh
            assertTrue(unknown.reason.contains("无法验证"))
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun refreshReadsOnlyExactRunInSurvivingRemoteWorkspace() = runBlocking {
        MockWebServer().use { server ->
            val client = server.gateway()
            val initial = requireNotNull(parseWorkspaceRemovalRun(response(), offer()))
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"remote-r"}]}"""))
            val wrongPath = response("failed", "/not-the-target")
            val wrongRun = response("failed").put("id", "some-other-run")
            server.enqueue(MockResponse().setBody(JSONArray().put(wrongPath).put(wrongRun)
                .put(response("succeeded").put("exitCode", 0)).toString()))
            val finished = client.readWorkspaceRemovalStatus(initial)
            assertEquals(WorkspaceRemovalStatus.SUCCEEDED, finished?.status)
            assertEquals(0, finished?.exitCode)
            val manifest = server.takeRequest()
            assertEquals("GET", manifest.method)
            assertEquals("/api/machines/machine%20%2F%20east/pi-web-plugins/manifest.json", manifest.path)
            val query = server.takeRequest()
            assertEquals("POST", query.method)
            assertEquals("/api/machines/machine%20%2F%20east/paired-plugin-backends/pi-web.terminal/projects/project%20one/workspaces/main/terminal.list-runs", query.path)
            assertEquals("pi_auth=fixture", query.getHeader("Cookie"))
            val payload = JSONObject(query.body.readUtf8())
            assertEquals("remote-r", payload.getString("revision"))
            val input = payload.getJSONObject("input")
            assertEquals("terminal-1", input.getString("terminalId"))
            val metadata = input.getJSONObject("metadata")
            assertEquals("workspace.delete", metadata.getString("pi.operation"))
            assertEquals(target, metadata.getString("target.workspaceId"))
            assertEquals(path, metadata.getString("target.workspacePath"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun queriesDoNotAcceptAnotherMachineOrUnverifiedCompletion() = runBlocking {
        MockWebServer().use { server ->
            val client = server.gateway()
            val initial = requireNotNull(parseWorkspaceRemovalRun(response(), offer()))
            val error = runCatching { client.forMachine("other-machine").readWorkspaceRemovalStatus(initial) }
            assertTrue(error.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"remote-r"}]}"""))
            server.enqueue(MockResponse().setBody(JSONArray()
                .put(response("succeeded").put("terminalId", "other-terminal"))
                .put(response("succeeded").put("workspaceId", "other-workspace"))
                .toString()))
            assertNull(client.readWorkspaceRemovalStatus(initial))
            assertEquals(2, server.requestCount)
            assertNull(parseWorkspaceRemovalRun(response("running").put("workspaceId", target), offer()))
        }
    }
    @Test fun removalHistoryDoesNotQueryUnverifiedOrAmbiguousExecutionWorkspaces() = runBlocking {
        MockWebServer().use { server ->
            val client = server.gateway()
            val projectId = "project one"
            val invalid = Workspace("invalid", projectId, "42", "Bad", false, routeIdentityVerified = false)
            val duplicate = Workspace("duplicate", projectId, "/work", "First", true)
            val reused = duplicate.copy(path = "/different")
            val foreign = Workspace("foreign", "another", "/foreign", "Other", true)
            assertTrue(client.removalHistory(projectId, listOf(invalid, duplicate, reused, foreign)).isEmpty())
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun supersededHistoryCannotSendTerminalQueryAfterManifestRead() = runBlocking {
        MockWebServer().use { server ->
            val active = java.util.concurrent.atomic.AtomicBoolean(true)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.path?.endsWith("/pi-web-plugins/manifest.json") == true) {
                        active.set(false)
                        return MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"sample"}]}""")
                    }
                    return MockResponse().setResponseCode(404)
                }
            }
            val client = server.gateway()
            val workspaces = listOf(Workspace("main", "project one", "/repo", "Main", true))
            val result = runCatching { client.removalHistory("project one", workspaces, active::get) }
            assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(1, server.requestCount)
            assertEquals("GET", server.takeRequest().method)
        }
    }
}
