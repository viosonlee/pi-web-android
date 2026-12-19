package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceGitTest {
    private val manifest = """{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"fixture-r"}]}"""
    private val status = """{"isGitRepo":true,"hash":"h","branch":"main","upstream":"origin/main","ahead":1,"behind":2,"submodules":["vendor"],"files":[{"path":"dir/a b.kt","oldPath":"old.kt","index":"renamed","workingTree":"modified","submoduleFromCommit":"a","submoduleToCommit":"b"}]}"""

    @Test fun readsMachineScopedGitStatusAndBothDiffModesWithExactWireFields() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("remote / one")
            val api = WorkspaceGitApi(client, "p / one", "w 船")
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setBody(status))
            val state = api.status()
            assertTrue(state.isRepository)
            assertEquals("origin/main", state.upstream)
            assertEquals(1, state.ahead)
            assertEquals(2, state.behind)
            assertEquals(listOf("vendor"), state.submodules)
            val file = state.files.single()
            assertEquals("old.kt", file.oldPath)
            assertEquals(GitState.RENAMED, file.index)
            assertEquals(GitState.MODIFIED, file.workingTree)
            assertEquals("a", file.submoduleFrom)
            val route = "/api/machines/remote%20%2F%20one/paired-plugin-backends/git/projects/p%20%2F%20one/workspaces/w%20%E8%88%B9"
            assertEquals("/api/machines/remote%20%2F%20one/pi-web-plugins/manifest.json", server.takeRequest().path)
            val statusRequest = server.takeRequest()
            assertEquals("POST", statusRequest.method)
            assertEquals("pi_auth=fixture", statusRequest.getHeader("Cookie"))
            assertEquals("$route/status", statusRequest.path)
            val statusBody = JSONObject(statusRequest.body.readUtf8())
            assertTrue(statusBody.isNull("input"))
            assertEquals("fixture-r", statusBody.getString("revision"))

            for (staged in listOf(false, true)) {
                server.enqueue(MockResponse().setBody(manifest))
                server.enqueue(MockResponse().setBody("""{"path":"dir/a b.kt","staged":$staged,"hash":"d","diff":"+alpha","truncated":$staged}"""))
                assertEquals(WorkspaceGitDiff("+alpha", staged), api.diff(file, staged))
                server.takeRequest()
                val diffRequest = server.takeRequest()
                assertEquals("$route/diff", diffRequest.path)
                val input = JSONObject(diffRequest.body.readUtf8()).getJSONObject("input")
                assertEquals(staged, input.getBoolean("staged"))
                assertEquals(file.path, input.getString("path"))
                assertEquals(setOf("path", "staged"), input.keys().asSequence().toSet())
            }
        }
    }

    @Test fun noRepositoryAndUnavailablePluginStayDistinct() = runBlocking {
        MockWebServer().use { server ->
            val api = WorkspaceGitApi(PiWebClient(ServerProfile("test", server.url("/").toString(), "")), "p", "w")
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setBody("""{"isGitRepo":false,"hash":"h","files":[]}"""))
            assertFalse(api.status().isRepository)
            assertEquals("/pi-web-plugins/manifest.json", server.takeRequest().path)
            assertEquals("/api/paired-plugin-backends/git/projects/p/workspaces/w/status", server.takeRequest().path)
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"git","backendRevision":"r"}]}"""))
            assertTrue(runCatching { api.status() }.exceptionOrNull() is PiWebException)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun doesNotAcceptDiffFromAnotherFileOrStage() = runBlocking {
        MockWebServer().use { server ->
            val api = WorkspaceGitApi(PiWebClient(ServerProfile("test", server.url("/").toString(), "")), "p", "w")
            val file = WorkspaceGitFile("one", null, GitState.MODIFIED, GitState.MODIFIED, null, null)
            for ((path, staged) in listOf("wrong" to true, "one" to false)) {
                server.enqueue(MockResponse().setBody(manifest))
                server.enqueue(MockResponse().setBody("""{"path":"$path","staged":$staged,"hash":"d","diff":"+fake","truncated":false}"""))
                assertTrue(runCatching { api.diff(file, true) }.exceptionOrNull() is PiWebException)
            }
        }
    }
}
