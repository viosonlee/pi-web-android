package org.viosonlee.piweb

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.ui.MarkdownText
import org.viosonlee.piweb.ui.CodeHighlighter
import org.viosonlee.piweb.ui.LocalCodeHighlighter
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.RawSourceClipboardAction
import org.viosonlee.piweb.ui.SyntaxStyleKind
import org.viosonlee.piweb.ui.SyntaxStyleSpan

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class MarkdownCodeSourceUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun copiesLiteralCrlfTabsUnicodeAndExtraBlankLinesWithSensitivePreviewDisabled() {
        val inner = "    val 猫 = \"🐈\"\t\r\n\r\n"
        MockWebServer().use { server ->
            val message = JSONObject().put("role", "assistant").put("content", "```Kotlin role=sample\r\n$inner\r\n```")
            server.enqueue(MockResponse().setBody(JSONObject().put("start", 0).put("total", 1)
                .put("messages", JSONArray().put(message)).toString()))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "fixture")).forMachine("far")
            val session = SessionInfo("s", "/work", "源码", "", "", 1, "", true)
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { ChatScreen(client, session, {}) } } } }
            ui.waitUntil(5_000) { ui.onAllNodesWithText("复制代码").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Kotlin").assertIsDisplayed()
            ui.onNodeWithText(inner).assertIsDisplayed()
            ui.onNodeWithText("复制代码").assertIsDisplayed().performClick()

            ui.runOnIdle {
                val clipboard = checkNotNull(ui.activity.getSystemService(ClipboardManager::class.java))
                val clip = checkNotNull(clipboard.primaryClip)
                assertEquals(1, clip.itemCount)
                assertEquals(inner, clip.getItemAt(0).text.toString())
                assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
            }
            assertEquals(1, server.requestCount)
            assertEquals("/api/machines/far/sessions/s/messages",
                server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    @Test fun finishingAFenceAppliesNativeHighlightsWithoutChangingSource() {
        val body = "val 猫 = 1"
        val open = "```kotlin\n$body"
        val markdown = mutableStateOf(open)
        val requests = CopyOnWriteArrayList<Triple<String, String?, String?>>()
        val fake = CodeHighlighter { source, language, basename ->
            requests += Triple(source, language, basename)
            listOf(SyntaxStyleSpan(0, 3, SyntaxStyleKind.KEYWORD))
        }
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            CompositionLocalProvider(LocalCodeHighlighter provides fake) { MarkdownText(markdown.value) }
        } } } }
        ui.onNodeWithText(body).assertIsDisplayed()
        assertTrue(requests.isEmpty())
        ui.runOnIdle { markdown.value = "$open\n```" }
        ui.waitUntil(5000) {
            ui.onNodeWithText(body).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
                ?.singleOrNull()?.spanStyles?.any { it.start == 0 && it.end == 3 } == true
        }
        assertEquals(listOf(Triple(body, "kotlin", null)), requests)
        ui.onNodeWithText("复制代码").performClick()
        ui.runOnIdle {
            assertEquals(body, ui.activity.getSystemService(ClipboardManager::class.java)
                ?.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test fun unfinishedTildeFenceRemainsRawAndHorizontallyScrollableOnNarrowScreen() {
        val source = "graph TD\nA[\"<b>原文，不渲染</b>\"] --> " + "Node".repeat(45) + "\n```\n"
        val unfinished = "前文\n~~~~mermaid\n$source"
        val live = mutableStateOf(unfinished)
        // Deliberately mount the native source entrypoint without a client/server/plugin fixture.
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { MarkdownText(live.value) } } } }

        ui.onNodeWithText("前文").assertIsDisplayed()
        ui.onNodeWithText("mermaid").assertIsDisplayed()
        ui.onNodeWithText(source).assertIsDisplayed()
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
            .assertIsDisplayed()
        ui.onNodeWithText("复制代码").performClick()
        ui.runOnIdle {
            val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
            assertEquals(source, clipboard?.primaryClip?.getItemAt(0)?.text.toString())
            live.value = unfinished + "~~~~ \t\n后文"
        }
        // The real closer no longer shows in the body, but the wrong marker remains literal.
        ui.onNodeWithText(source.removeSuffix("\n")).assertIsDisplayed()
        ui.onNodeWithText("后文").assertIsDisplayed()
    }

    @Test fun oversizedCopyIsUnavailableWithoutTouchingTheExistingClipboard() {
        val tooLong = "代码太长，无法一键复制"
        val label = "复制代码"
        val largeSource = "a".repeat(100_001)
        ui.runOnUiThread {
            val clipboard = checkNotNull(ui.activity.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "unchanged"))
            ui.activity.setContent { PiWebTheme { Surface { RawSourceClipboardAction(largeSource, label, tooLong) } } }
        }
        ui.onNodeWithText(tooLong).assertIsDisplayed()
        assertTrue(ui.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty())
        ui.runOnIdle {
            val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
            assertEquals("unchanged", clipboard?.primaryClip?.getItemAt(0)?.text.toString())
        }
    }
}
