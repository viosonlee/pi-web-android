package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectSettingsTest {
    @Test fun scopedLoadAndClearUseWebContract() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"project":{"id":"repo a","name":"Old","path":"/srv/repo","worktreeFolder":"../trees"},"worktreeFolder":{"path":"/srv/trees","source":"project"}}"""))
            server.enqueue(MockResponse().setBody("""{"id":"repo a","name":"New","path":"/srv/repo"}"""))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "")).forMachine("remote pi")
            val settings = client.projectSettings("repo a")
            assertEquals("/srv/trees", settings.effectiveFolder)
            assertEquals("../trees", settings.overrideFolder)
            assertEquals(FolderSource.PROJECT, settings.source)
            assertNull(settings.patch(" Old ", "../trees"))
            val patch = checkNotNull(settings.patch(" New ", " "))
            assertEquals("New", client.saveProjectSettings("repo a", patch).name)
            val read = server.takeRequest()
            val write = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/machines/remote%20pi/projects/repo%20a/settings", read.path)
            assertEquals("PATCH", write.method)
            assertEquals("/api/machines/remote%20pi/projects/repo%20a", write.path)
            val actual = JSONObject(write.body.readUtf8())
            assertEquals("New", actual.getJSONObject("set").getString("name"))
            assertFalse(actual.getJSONObject("set").has("worktreeFolder"))
            assertEquals("/worktreeFolder", actual.getJSONArray("unset").getString(0))
        }
    }

    @Test fun relativeOverrideIsNotResolvedOnAndroidAndEnvironmentDoesNotWriteFolder() {
        val settings = ProjectSettings(Project("p", "Repo", "/repo"), null, "/machine", FolderSource.MACHINE, null)
        val patch = checkNotNull(settings.patch("Repo", " ../other "))
        assertEquals("../other", patch.getJSONObject("set").getString("worktreeFolder"))
        assertFalse(patch.has("unset"))
        val locked = settings.copy(overrideFolder = "old", source = FolderSource.ENVIRONMENT)
        assertTrue(locked.locked)
        assertNull(locked.patch("Repo", "new"))
        assertNull(locked.patch("Repo", ""))
        val rename = checkNotNull(locked.patch("New", "new"))
        assertEquals(1, rename.getJSONObject("set").length())
        assertFalse(rename.has("unset"))
    }

    @Test fun mismatchedProjectIsRejectedEvenWhenSettingsOtherwiseValid() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"project":{"id":"some-other","name":"Other","path":"/other"},"worktreeFolder":{"path":"/other-trees","source":"suggested"}}"""))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            assertTrue(runCatching { client.projectSettings("wanted") }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun suggestionUsesRemotePathSyntaxAndSanitizedBranch() {
        assertEquals("/parent/新 功能", worktreeDestinationSuggestion("/parent/", " 新 功能 "))
        assertEquals("C:\\trees\\日本語", worktreeDestinationSuggestion("C:\\trees", "日本語"))
        assertEquals("\\\\host\\share\\topic", worktreeDestinationSuggestion("\\\\host\\share\\", "topic"))
        assertEquals("", worktreeDestinationSuggestion("/parent", "../other"))
        assertEquals("", worktreeDestinationSuggestion("relative", "topic"))
        assertEquals("", worktreeDestinationSuggestion("", "topic"))
        assertEquals("新-功能", worktreeBranchSuggestion("新 功能"))
        assertEquals("worktree-HEAD", worktreeBranchSuggestion("HEAD"))
    }
}
