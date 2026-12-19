package org.viosonlee.piweb

import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h680dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceFileSourceCopyUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun copiesCompleteFileSourceVerbatimButDoesNotOfferCopyForTruncatedPreview() {
        val full = "  // 原文 \r\n\tval value = \"雪\"  \r\n\r\n"
        val partial = "truncated preview — not the original"
        val fullName = "complete.kt"
        val partialName = "partial.txt"
        val prefix = "/api/machines/far/projects/p/workspaces/w"
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = request.requestUrl
                    return when {
                        request.method != "GET" -> MockResponse().setResponseCode(405)
                        url?.encodedPath == "$prefix/tree" && url.queryParameter("path") == "" ->
                            MockResponse().setBody(
                                """{"path":"","entries":[{"name":"$fullName","path":"$fullName","type":"file"},{"name":"$partialName","path":"$partialName","type":"file"}],"truncated":false}""",
                            )
                        url?.encodedPath == "$prefix/file" -> when (url.queryParameter("path")) {
                            fullName -> fixtureContent(fullName, full, truncated = false)
                            partialName -> fixtureContent(partialName, partial, truncated = true)
                            else -> MockResponse().setResponseCode(404)
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("far")
            ui.runOnUiThread {
                ui.activity.setContent {
                    PiWebTheme { Surface {
                        FilesScreen(client, Project("p", "文件测试", "/repo"), Workspace("w", "p", "/repo", "main", true)) {}
                    } }
                }
            }
            try {
                await(fullName)
                ui.onNodeWithText(fullName).performClick()
                await("复制原文")
                ui.onNodeWithText("复制原文").assertIsDisplayed().performClick()
                assertClipboard(full)
                ui.onNodeWithContentDescription("返回").performClick()

                await(partialName)
                ui.onNodeWithText(partialName).performClick()
                await("内容已截断，为只读模式，禁止编辑保存以防数据丢失。")
                ui.onNodeWithText(partial).assertExists()
                ui.onNodeWithText("复制原文").assertDoesNotExist()
                ui.onNodeWithText("编辑").assertDoesNotExist()
                assertClipboard(full)
                assertEquals(
                    listOf(fullName, partialName),
                    requests.filter { it.requestUrl?.encodedPath == "$prefix/file" }
                        .map { it.requestUrl?.queryParameter("path") },
                )
                assertTrue(requests.all { it.method == "GET" })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    private fun fixtureContent(path: String, text: String, truncated: Boolean) = MockResponse().setBody(
        JSONObject().put("path", path).put("content", text).put("truncated", truncated).put("binary", false)
            .put("size", text.encodeToByteArray().size + (if (truncated) 1024 else 0))
            .put("modifiedAt", "2026-12-20T00:00:00.000Z").toString(),
    )

    private fun await(text: String) =
        ui.waitUntil(7000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun assertClipboard(expected: String) = ui.runOnUiThread {
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        assertArrayEquals(
            expected.encodeToByteArray(),
            clipboard?.primaryClip?.getItemAt(0)?.text?.toString()?.encodeToByteArray(),
        )
    }
}
