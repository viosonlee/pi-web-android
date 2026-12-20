package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.RememberedFileLocation
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class RememberedFileLocationUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun exactPreviouslyOpenedFileRestoresThroughVerifiedListingInPreviewMode() {
        withFiles { paths, _ ->
            waitVisible("恢复文件的只读预览")
            ui.onNodeWithText("编辑").assertIsDisplayed()
            ui.onNodeWithText("保存").assertDoesNotExist()
            assertEquals(listOf("tree:notes", "file:notes/readme.md"), paths.toList())
        }
    }

    @Test fun returningToRootCancelsThePendingAutomaticPreview() {
        withFiles(hold = true) { paths, release ->
            ui.waitUntil(8000) { "file:notes/readme.md" in paths }
            ui.onNodeWithText("根目录").performClick()
            waitVisible("空目录。")
            release.countDown()
            ui.waitForIdle()
            ui.onNodeWithText("空目录。").assertIsDisplayed()
            ui.onNodeWithText("恢复文件的只读预览").assertDoesNotExist()
            assertTrue(paths.any { it == "tree:" })
        }
    }

    @Test fun actualActivityRestoresTheSelectedWorkspaceFileAfterRecreation() {
        MockWebServer().use { server ->
            val reads = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val part = url.pathSegments.last()
                    if (request.method != "GET") return MockResponse().setResponseCode(405)
                    val path = url.queryParameter("path").orEmpty()
                    val response = when {
                        url.encodedPath == "/api/machines" -> """{"machines":[]}"""
                        url.encodedPath == "/api/machines/local/projects" ->
                            """[{"id":"p","name":"文件项目","path":"/work"}]"""
                        url.encodedPath == "/api/machines/local/projects/p/workspaces" ->
                            """{"workspaces":[{"id":"w","projectId":"p","path":"/work","label":"文件夹具","isMain":true}]}"""
                        part == "tree" && path == "" ->
                            """{"path":"","entries":[{"name":"notes","path":"notes","type":"directory"}]}"""
                        part == "tree" && path == "notes" ->
                            """{"path":"notes","entries":[{"name":"readme.md","path":"notes/readme.md","type":"file"}]}"""
                        part == "file" -> {
                            reads += path
                            """{"path":"notes/readme.md","content":"上次已打开的夹具文件","size":11}"""
                        }
                        else -> "[]"
                    }
                    return MockResponse().setBody(response)
                }
            }
            val prefs = ui.activity.applicationContext.getSharedPreferences("servers", android.content.Context.MODE_PRIVATE)
            val updates = ui.activity.applicationContext.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
            try {
                // Make this Activity fixture fully local; update checks have their own tests.
                assertTrue(updates.edit().clear().putString("url", "").commit())
                assertTrue(prefs.edit().clear().putString("baseUrl", server.url("/").toString().trimEnd('/'))
                    .putString("cookie", "pi_auth=fake")
                    .putString("readingIncarnation", java.util.UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitVisible("文件夹具 · 主工作区")
                ui.onNodeWithText("文件夹具 · 主工作区").performClick()
                val files = hasText("文件") and hasClickAction() and isEnabled()
                ui.waitUntil(8000) { ui.onAllNodes(files).fetchSemanticsNodes().size == 1 }
                ui.onNode(files).performClick()
                waitVisible("notes")
                ui.onNodeWithText("notes").performClick()
                waitVisible("readme.md")
                ui.onNodeWithText("readme.md").performClick()
                waitVisible("上次已打开的夹具文件")
                ui.waitForIdle()

                ui.activityRule.scenario.recreate()
                waitVisible("上次已打开的夹具文件")
                assertEquals(listOf("notes/readme.md", "notes/readme.md"), reads.toList())
                ui.onNodeWithText("编辑").assertIsDisplayed()
                ui.onNodeWithText("保存").assertDoesNotExist()
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
                updates.edit().clear().commit()
            }
        }
    }

    private fun withFiles(hold: Boolean = false, test: (List<String>, CountDownLatch) -> Unit) {
        val release = CountDownLatch(if (hold) 1 else 0)
        MockWebServer().use { server ->
            val paths = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val kind = url.pathSegments.last()
                    val path = url.queryParameter("path") ?: ""
                    if (request.method != "GET") return MockResponse().setResponseCode(405)
                    if (kind == "tree" || kind == "file") paths += "$kind:$path"
                    return when (kind) {
                        "tree" -> if (path == "notes") MockResponse().setBody(
                            """{"path":"notes","entries":[{"name":"readme.md","path":"notes/readme.md","type":"file","size":10}]}""",
                        ) else MockResponse().setBody("""{"path":"","entries":[]}""")
                        "file" -> if (release.await(20, TimeUnit.SECONDS)) MockResponse().setBody(
                            """{"path":"notes/readme.md","size":10,"content":"恢复文件的只读预览"}""",
                        ) else MockResponse().setResponseCode(504)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            try {
                ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                    FilesScreen(client, Project("p", "文件测试", "/work"), Workspace("w", "p", "/work", "主目录", true),
                        initialLocation = RememberedFileLocation("notes", "notes/readme.md")) {}
                } } } }
                test(paths, release)
            } finally {
                release.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
            }
        }
    }

    private fun waitVisible(label: String) {
        ui.waitUntil(8000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(label).isDisplayed()
        }
    }
}
