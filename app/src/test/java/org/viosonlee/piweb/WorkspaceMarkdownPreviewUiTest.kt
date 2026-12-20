package org.viosonlee.piweb

import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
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
import org.viosonlee.piweb.ui.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-mdpi")
class WorkspaceMarkdownPreviewUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun confirmedMarkdownOpensRawAndOffersLocalPreviewWithoutRefetchOrLosingOriginal() {
        val path = "readme.md"
        val fence = "flowchart TD\r\nA-->B"
        val source = "# Workspace notes\r\n\r\n![example](https://images.invalid/sample.png)\r\n\r\n" +
            "```mermaid\r\n$fence\r\n```"
        withFile(path, source, truncated = false) { output, requests ->
            waitFor(path)
            ui.onNodeWithText(path).performClick()
            waitFor("预览 Markdown")
            ui.onNodeWithText(source).assertExists()
            ui.onNodeWithText("生成图表").assertDoesNotExist()
            ui.onNodeWithText("预览 Markdown").performClick()
            waitFor("Workspace notes")
            ui.onNodeWithText("［已省略图片］").assertExists()
            waitFor("生成图表")
            assertTrue(output.isEmpty())
            ui.onNodeWithText("生成图表").performClick()
            waitFor("测试图表")
            assertEquals(listOf(fence), output.toList())
            ui.onNodeWithText("复制原文").performClick()
            ui.runOnUiThread {
                val mgr = ui.activity.getSystemService(ClipboardManager::class.java)
                assertEquals(source, mgr?.primaryClip?.getItemAt(0)?.text?.toString())
            }
            ui.onNodeWithText("查看 Markdown 原文").performClick()
            waitFor(source)
            ui.onNodeWithText("测试图表").assertDoesNotExist()
            assertEquals(listOf("/tree", "/file"), requests.toList())
        }
    }

    @Test fun truncatedMarkdownMayShowFormattingButNeverStartsAnEnhancedRenderer() {
        val path = "partial.md"
        val source = "# Partial notes\n\n```mermaid\nflowchart TD\nA-->B\n```"
        withFile(path, source, truncated = true) { output, _ ->
            waitFor(path)
            ui.onNodeWithText(path).performClick()
            waitFor("预览 Markdown")
            ui.onNodeWithText("预览 Markdown").performClick()
            waitFor("Partial notes")
            ui.onNodeWithText("语法高亮").assertDoesNotExist()
            ui.onNodeWithText("生成图表").assertDoesNotExist()
            ui.onNodeWithText("复制原文").assertDoesNotExist()
            ui.onNodeWithText("编辑").assertDoesNotExist()
            assertTrue(output.isEmpty())
        }
    }

    private fun withFile(
        path: String,
        source: String,
        truncated: Boolean,
        actions: (List<String>, List<String>) -> Unit,
    ) {
        val received = CopyOnWriteArrayList<String>()
        val rendered = CopyOnWriteArrayList<String>()
        val base = "/api/machines/far/projects/p/workspaces/w"
        val scope = MermaidPreviewScope({ true }, object : MermaidSurface {
            @Composable override fun Content(source: String, onComplete: (Boolean) -> Unit) {
                LaunchedEffect(source) { rendered += source; onComplete(true) }
                Text("测试图表")
            }
        })
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val endpoint = request.requestUrl?.encodedPath ?: return MockResponse().setResponseCode(400)
                    received += endpoint.removePrefix(base)
                    return when {
                        endpoint == "$base/tree" && request.method == "GET" ->
                            MockResponse().setBody("""{"path":"","entries":[{"name":"$path","path":"$path","type":"file"}]}""")
                        endpoint == "$base/file" && request.method == "GET" &&
                            request.requestUrl?.queryParameter("path") == path ->
                            MockResponse().setBody(JSONObject().put("path", path).put("content", source)
                                .put("mediaType", "markdown").put("language", "markdown")
                                .put("truncated", truncated).put("binary", false).put("size", source.length)
                                .put("modifiedAt", "2026-12-20T00:00:00.000Z").toString())
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("far")
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                CompositionLocalProvider(LocalMermaidPreviewScope provides scope) {
                    FilesScreen(client, Project("p", "Files", "/repo"), Workspace("w", "p", "/repo", "main", true)) {}
                }
            } } } }
            try { actions(rendered, received) }
            finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    private fun waitFor(value: String) = ui.waitUntil(7000) {
        ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }
}
