package org.viosonlee.piweb

import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import org.viosonlee.piweb.ui.CodeHighlighter
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.LocalCodeHighlighter
import org.viosonlee.piweb.ui.SyntaxStyleKind
import org.viosonlee.piweb.ui.SyntaxStyleSpan
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h680dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceFileSourceCopyUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun highlightsCompleteSourceWithoutChangingCopyButDoesNotHighlightTruncatedPreview() {
        val full = "  // 原文 \r\n\tval value = \"雪\"  \r\n\r\n"
        val partial = "truncated preview — not the original"
        val fullName = "complete.kt"
        val partialName = "partial.txt"
        val folder = "Source"
        val keyword = full.indexOf("val")
        val style = SyntaxStyleSpan(keyword, keyword + 3, SyntaxStyleKind.KEYWORD)
        val highlights = CopyOnWriteArrayList<Triple<String, String?, String?>>()
        val highlighter = CodeHighlighter { source, language, basename ->
            highlights.add(Triple(source, language, basename))
            listOf(style)
        }
        val prefix = "/api/machines/far/projects/p/workspaces/w"
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = request.requestUrl
                    return when {
                        request.method != "GET" -> MockResponse().setResponseCode(405)
                        url?.encodedPath == "$prefix/tree" -> when (url.queryParameter("path")) {
                            "" -> MockResponse().setBody(
                                """{"path":"","entries":[{"name":"$folder","path":"$folder","type":"directory"}]}""",
                            )
                            folder -> MockResponse().setBody(
                                """{"path":"$folder","entries":[{"name":"$fullName","path":"$folder/$fullName","type":"file"},{"name":"$partialName","path":"$folder/$partialName","type":"file"}],"truncated":false}""",
                            )
                            else -> MockResponse().setResponseCode(404)
                        }
                        url?.encodedPath == "$prefix/file" -> when (url.queryParameter("path")) {
                            "$folder/$fullName" -> fixtureContent("$folder/$fullName", full, truncated = false)
                            "$folder/$partialName" -> fixtureContent("$folder/$partialName", partial, truncated = true)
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
                        CompositionLocalProvider(LocalCodeHighlighter provides highlighter) {
                            FilesScreen(client, Project("p", "文件测试", "/repo"), Workspace("w", "p", "/repo", "main", true)) {}
                        }
                    } }
                }
            }
            try {
                await(folder)
                ui.onNodeWithText(folder).performClick()
                await(fullName)
                ui.onNodeWithText(fullName).performClick()
                await("复制原文")
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText(full).fetchSemanticsNodes().any { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { rendered ->
                            rendered.text == full && rendered.spanStyles.any { span ->
                                span.start == style.start && span.end == style.end
                            }
                        }
                    }
                }
                assertEquals(listOf(Triple(full, "kotlin", fullName)), highlights.toList())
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
                assertEquals(listOf(Triple(full, "kotlin", fullName)), highlights.toList())
                assertEquals(
                    listOf("$folder/$fullName", "$folder/$partialName"),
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
            .put("language", "kotlin")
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
