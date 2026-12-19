package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
        assertEquals(WorkspaceRemovalRun("run-1", WorkspaceRemovalStatus.QUEUED),
            parseWorkspaceRemovalRun(response("queued"), expected))
        assertEquals(WorkspaceRemovalRun("run-1", WorkspaceRemovalStatus.RUNNING),
            parseWorkspaceRemovalRun(response(), expected))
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
            assertEquals(WorkspaceRemovalRun("run-1", WorkspaceRemovalStatus.RUNNING), result.run)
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
}
