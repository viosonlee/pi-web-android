package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorktreeFlowsTest {
    @Test fun agentDispatchUsesConfiguredParentAndReturnsExactConversation() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"workflows","pairedRequestVersion":1,"backendRevision":"r"}]}"""))
            server.enqueue(MockResponse().setBody("""{"workspacePath":"/repo","branches":["main"]}"""))
            server.enqueue(MockResponse().setBody("""{"workspaceId":"root","sessionId":"abc"}"""))
            val api = WorktreeFlows(PiWebClient(ServerProfile("test", server.url("/").toString(),"")).forMachine("east"),"repo")
            assertEquals(listOf("main"), api.prepare().branches)
            assertEquals("root" to "abc", api.dispatch("HEAD", "实现筛选", "/trees"))
            server.takeRequest()
            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("/api/machines/east/paired-plugin-backends/workflows/projects/repo/dispatch", request.path)
            val data = JSONObject(request.body.readUtf8()).getJSONObject("input")
            assertEquals("实现筛选", data.getString("description"))
            assertEquals("/trees", data.getString("worktreeParent"))
        }
    }
    @Test fun remoteCreationUsesRemoteManifestAndProjectScopedVerifiedOperation() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"plugins":[{"id":"workflows","backendRevision":"revision","pairedRequestVersion":1}]}"""))
            s.enqueue(MockResponse().setBody("""{"workspacePath":"/repo","manual":{"startingRefs":["refs/heads/main"]}}"""))
            s.enqueue(MockResponse().setBody("""{"path":"/worktrees/new","warning":"see logs"}"""))
            val client = PiWebClient(ServerProfile("test",s.url("/").toString(),"pi_auth=fixture")).forMachine("remote host")
            val flow = WorktreeFlows(client, "p/q")
            assertEquals(listOf("refs/heads/main"), flow.prepare().manualRefs)
            assertEquals(WorktreeCreated("/worktrees/new", "see logs"), flow.create("/worktrees/new", "test/new", "HEAD"))
            assertEquals("/api/machines/remote%20host/pi-web-plugins/manifest.json", s.takeRequest().path)
            val prep = s.takeRequest()
            assertEquals("/api/machines/remote%20host/paired-plugin-backends/workflows/projects/p%2Fq/prepare", prep.path)
            assertTrue(JSONObject(prep.body.readUtf8()).isNull("input"))
            val create = s.takeRequest()
            assertTrue(create.path!!.endsWith("/create-worktree"))
            assertEquals("pi_auth=fixture", create.getHeader("Cookie"))
            val envelope = JSONObject(create.body.readUtf8())
            assertEquals("project", envelope.getString("scope"))
            assertEquals("p/q", envelope.getString("projectId"))
            assertEquals("revision", envelope.getString("revision"))
            assertEquals("test/new", envelope.getJSONObject("input").getString("branch"))
        }
    }

    @Test fun localOldBackendDoesNotAdvertiseManualCreation() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"plugins":[{"id":"workflows","backendRevision":"revision","pairedRequestVersion":1}]}"""))
            s.enqueue(MockResponse().setBody("""{"workspacePath":"/repo"}"""))
            val flow = WorktreeFlows(PiWebClient(ServerProfile("test",s.url("/").toString(),"")), "p")
            assertNull(flow.prepare().manualRefs)
            assertEquals("/pi-web-plugins/manifest.json", s.takeRequest().path)
            assertEquals("/api/paired-plugin-backends/workflows/projects/p/prepare", s.takeRequest().path)
        }
    }

    @Test fun warnsBeforeSubmittingRelativeOrDirectoryOnlyDestinations() {
        assertTrue(isWorktreeDestination("/worktree/my-branch"))
        assertTrue(isWorktreeDestination("C:\\worktree\\my-branch"))
        assertTrue(isWorktreeDestination("\\\\host\\share\\branch"))
        assertFalse(isWorktreeDestination("worktree/relative"))
        assertFalse(isWorktreeDestination("/worktree/"))
        assertFalse(isWorktreeDestination("C:\\worktree\\"))
    }
}
