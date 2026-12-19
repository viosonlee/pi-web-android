package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import org.viosonlee.piweb.ui.PiWebTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class ArchivedTranscriptReloadUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun archivedReloadRejectsInFlightOlderPageAndRestoresPaginationAtTheAnchor() {
        MockWebServer().use { server ->
            val calls = LinkedBlockingQueue<String>()
            val tailReads = AtomicInteger()
            val earlierReads = AtomicInteger()
            val releaseStale = CountDownLatch(1)
            val staleReturned = CountDownLatch(1)
            val releaseReload = CountDownLatch(1)
            val releaseFreshEarlier = CountDownLatch(1)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    if (url.pathSegments.last() != "messages") return MockResponse().setResponseCode(404)
                    val before = url.queryParameter("before")
                    return if (before == null) {
                        val read = tailReads.incrementAndGet()
                        calls.add("tail:$read")
                        if (read == 1) page(10, 30, 30) else {
                            if (!releaseReload.await(12, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            // Valid identical overlap keeps the previously loaded rows 10 and 11.
                            page(12, 31, 31)
                        }
                    } else {
                        val read = earlierReads.incrementAndGet()
                        calls.add("earlier:$read:$before")
                        if (read == 1) {
                            if (!releaseStale.await(12, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            page(0, 10, 30, "旧响应").also { staleReturned.countDown() }
                        } else {
                            if (!releaseFreshEarlier.await(12, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            page(0, 10, 31, "有效前缀")
                        }
                    }
                }
            }
            try {
                openArchived(server)
                expectCall(calls, "tail:1")
                ui.waitUntil(5000) { hasTextNode("归档消息-29") }
                ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                val anchor = ui.onNodeWithText("归档消息-10")
                anchor.assertIsDisplayed()
                val y = anchor.fetchSemanticsNode().boundsInRoot.top

                ui.onNodeWithText("加载较早的消息").performClick()
                expectCall(calls, "earlier:1:10")
                ui.onNodeWithContentDescription("刷新").performClick()
                expectCall(calls, "tail:2")
                // The old transcript stays in place, but its cursor cannot start another read.
                ui.onNodeWithText("加载较早的消息").assertIsNotEnabled()
                assertEquals(y, anchor.fetchSemanticsNode().boundsInRoot.top, 2f)
                releaseStale.countDown()
                assertTrue(staleReturned.await(3, TimeUnit.SECONDS))
                releaseReload.countDown()
                ui.waitUntil(5000) { ui.onAllNodes(hasText("加载较早的消息") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                assertEquals(y, anchor.fetchSemanticsNode().boundsInRoot.top, 2f)

                ui.onNodeWithText("加载较早的消息").performClick()
                expectCall(calls, "earlier:2:10")
                ui.onNodeWithText("正在加载较早的消息…").assertIsNotEnabled()
                releaseFreshEarlier.countDown()
                ui.waitUntil(5000) {
                    ui.onAllNodesWithText("加载较早的消息", substring = true).fetchSemanticsNodes().isEmpty() &&
                        anchor.isDisplayed()
                }
                assertEquals(y, anchor.fetchSemanticsNode().boundsInRoot.top, 2f)
                ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                ui.onNodeWithText("有效前缀-0").assertIsDisplayed()
                ui.onNodeWithText("旧响应-0").assertDoesNotExist()
            } finally {
                releaseStale.countDown()
                releaseReload.countDown()
                releaseFreshEarlier.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun failedArchivedReloadKeepsLastKnownPageAndItsCursor() {
        MockWebServer().use { server ->
            val calls = LinkedBlockingQueue<String>()
            val tailReads = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    if (url.pathSegments.last() != "messages") return MockResponse().setResponseCode(404)
                    val before = url.queryParameter("before")
                    if (before == null) {
                        val read = tailReads.incrementAndGet()
                        calls.add("tail:$read")
                        return if (read == 1) page(10, 30, 30) else MockResponse().setResponseCode(500)
                    }
                    calls.add("earlier:$before")
                    return page(0, 10, 30, "有效前缀")
                }
            }
            try {
                openArchived(server)
                expectCall(calls, "tail:1")
                ui.waitUntil(5000) { hasTextNode("归档消息-29") }
                ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                ui.onNodeWithContentDescription("刷新").performClick()
                expectCall(calls, "tail:2")
                ui.waitUntil(5000) { hasTextNode("无法读取已归档会话") }
                ui.onNodeWithText("归档消息-10").assertIsDisplayed()
                ui.onNodeWithText("加载较早的消息").assertIsEnabled().performClick()
                expectCall(calls, "earlier:10")
                ui.waitUntil(5000) { !hasTextNode("加载较早的消息", substring = true) }
                ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                ui.onNodeWithText("有效前缀-0").assertIsDisplayed()
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    private fun openArchived(server: MockWebServer) {
        val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=test"))
        val session = SessionInfo("s", "/work", "归档会话", "", "", 30, "", true)
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { ChatScreen(client, session, {}) } } } }
    }

    private fun expectCall(calls: LinkedBlockingQueue<String>, expected: String) {
        // Advance Compose's frame clock so LaunchedEffect can start before the assertion.
        ui.waitUntil(5000) { calls.peek() != null }
        assertEquals(expected, calls.poll())
    }

    private fun hasTextNode(text: String, substring: Boolean = false): Boolean =
        ui.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty()

    private fun page(from: Int, end: Int, total: Int, prefix: String = "归档消息"): MockResponse {
        val messages = JSONArray()
        for (index in from until end) {
            messages.put(JSONObject().put("role", "user").put("entryId", "e$index").put("content", "$prefix-$index"))
        }
        return MockResponse().setBody(JSONObject().put("messages", messages).put("start", from).put("total", total).toString())
    }
}
