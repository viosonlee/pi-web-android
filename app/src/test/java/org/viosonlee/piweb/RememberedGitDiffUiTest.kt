package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.RememberedGitChange
import org.viosonlee.piweb.ui.WorkspaceGitScreen
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class RememberedGitDiffUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun restoresOnlyTheVerifiedExactDiffInTheSavedWorkspace() =
        withChanges("folder/report.txt") { trace ->
            waitVisible("+restored snapshot")
            assertEquals(listOf("status", "diff:folder/report.txt"), trace.toList())
        }

    @Test fun aRemovedSavedDiffOnlyShowsTheCurrentGitStatus() =
        withChanges("folder/removed.txt") { trace ->
            waitVisible("folder/report.txt")
            ui.onNodeWithText("+restored snapshot").assertDoesNotExist()
            assertEquals(listOf("status"), trace.toList())
        }

    @Test fun actualAppRestoresTheSameDiffAfterRecreation() {
        MockWebServer().use { server ->
            val reads = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val endpoint = url.pathSegments.last()
                    return when {
                        url.encodedPath == "/api/machines" -> MockResponse().setBody("""{"machines":[]}""")
                        url.encodedPath == "/api/machines/local/projects" ->
                            MockResponse().setBody("""[{"id":"p","name":"Git 夹具项目","path":"/work"}]""")
                        url.encodedPath == "/api/machines/local/projects/p/workspaces" ->
                            MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","label":"Git 夹具目录","isMain":true}]}""")
                        endpoint == "manifest.json" ->
                            MockResponse().setBody("""{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"rev"}]}""")
                        endpoint == "status" ->
                            MockResponse().setBody("""{"isGitRepo":true,"hash":"test","files":[{"path":"other.txt","index":"unmodified","workingTree":"modified"},{"path":"notes/report.txt","index":"unmodified","workingTree":"modified"}]}""")
                        endpoint == "diff" -> {
                            val path = JSONObject(request.body.readUtf8()).getJSONObject("input").getString("path")
                            reads += path
                            MockResponse().setBody("""{"path":"notes/report.txt","staged":false,"hash":"test","diff":"+same report","truncated":false}""")
                        }
                        else -> MockResponse().setBody("[]")
                    }
                }
            }
            val prefs = ui.activity.applicationContext.getSharedPreferences("servers", android.content.Context.MODE_PRIVATE)
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", server.url("/").toString().trimEnd('/'))
                    .putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", java.util.UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitVisible("Git 夹具目录 · 主工作区")
                ui.onNodeWithText("Git 夹具目录 · 主工作区").performClick()
                val gitPanel = hasText("Git") and hasClickAction() and isEnabled()
                ui.waitUntil(8000) { ui.onAllNodes(gitPanel).fetchSemanticsNodes().size == 1 }
                ui.onNode(gitPanel).performClick()
                waitVisible("notes/report.txt")
                ui.onNodeWithText("notes/report.txt").performClick()
                waitVisible("+same report")
                ui.waitForIdle()
                assertEquals(listOf("notes/report.txt"), reads.toList())

                ui.activityRule.scenario.recreate()
                waitVisible("+same report")
                assertEquals(listOf("notes/report.txt", "notes/report.txt"), reads.toList())
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
            }
        }
    }

    private fun withChanges(saved: String, test: (List<String>) -> Unit) {
        MockWebServer().use { server ->
            val trace = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"rev"}]}""")
                    "status" -> {
                        trace += "status"
                        MockResponse().setBody("""{"isGitRepo":true,"hash":"test","files":[{"path":"other.txt","index":"unmodified","workingTree":"modified"},{"path":"folder/report.txt","index":"unmodified","workingTree":"modified"}]}""")
                    }
                    "diff" -> {
                        val path = JSONObject(request.body.readUtf8()).getJSONObject("input").getString("path")
                        trace += "diff:$path"
                        MockResponse().setBody("""{"path":"folder/report.txt","staged":false,"hash":"test","diff":"+restored snapshot","truncated":false}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            try {
                ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                    WorkspaceGitScreen(client, Project("p", "项目", "/work"), Workspace("w", "p", "/work", "", true),
                        refreshIntervalMillis = 60_000, initialDiff = RememberedGitChange(saved)) {}
                } } } }
                test(trace)
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
            }
        }
    }

    private fun waitVisible(value: String) {
        ui.waitUntil(7000) {
            ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(value).isDisplayed()
        }
    }
}
