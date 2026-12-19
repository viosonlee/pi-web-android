package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.ui.PiWebTheme
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class TranscriptPaginationUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun page(from: Int, end: Int): JSONObject {
        val messages = JSONArray()
        for (index in from until end) {
            messages.put(JSONObject().put("role", "user").put("entryId", "e$index").put("content", "会話-$index"))
        }
        return JSONObject().put("messages", messages).put("start", from).put("total", 30)
    }

    @Test fun opensOlderHistoryWithoutMovingTheVisibleMessageThenLeavesItInPlaceOnLiveAppend() {
        MockWebServer().use { server ->
            val cursors = LinkedBlockingQueue<String>()
            val sockets = LinkedBlockingQueue<WebSocket>()
            val startup = ChatStartupTestTrace()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    startup.request(request)
                    return when (request.requestUrl!!.pathSegments.last()) {
                        "events" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                startup.mark("fixture WebSocket opened")
                                sockets.add(webSocket)
                            }
                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                        })
                        "transcript-snapshot" -> {
                            startup.mark("fixture supplied transcript snapshot")
                            MockResponse().setBody(JSONObject().put("page", page(10, 30)).put("seq", 90).toString())
                        }
                        "messages" -> {
                            cursors.add(request.requestUrl!!.queryParameter("before")!!)
                            MockResponse().setBody(page(0, 10).toString())
                        }
                        "notifications" -> MockResponse().setBody("""{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":0},"dismissThrough":{"order":0,"overflowWatermark":0},"notifications":[]}""")
                        "commands" -> MockResponse().setBody("[]")
                        else -> MockResponse().setBody("{}")
                    }
                }
            }
            val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=test"))
            val session = SessionInfo("s", "/work", "测试", "", "", 30, "", false)
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { ChatScreen(client, session, {}) } } } }
            startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) {
                ui.waitUntil(5000) { ui.onAllNodesWithText("会話-29").fetchSemanticsNodes().isNotEmpty() }
            }
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            val first = ui.onNodeWithText("会話-10")
            first.assertIsDisplayed()
            val beforeY = first.fetchSemanticsNode().boundsInRoot.top
            ui.onNodeWithText("加载较早的消息").performClick()
            assertEquals("10", cursors.poll(3, TimeUnit.SECONDS))
            ui.waitUntil(5000) {
                // Once pagination completes, the loading button is gone. The previous row can
                // be clipped above the preserved anchor, so don't require it to be displayed.
                ui.onAllNodesWithText("加载较早的消息", substring = true).fetchSemanticsNodes().isEmpty() &&
                    first.isDisplayed()
            }
            first.assertIsDisplayed()
            assertEquals(beforeY, first.fetchSemanticsNode().boundsInRoot.top, 2f)
            val ws = checkNotNull(sockets.poll(2, TimeUnit.SECONDS))
            ws.send("""{"type":"message.append","seq":91,"message":{"role":"user","content":"刚收到的新消息"}}""")
            ws.send("""{"type":"session.name","seq":92,"name":"实时会话"}""")
            ui.waitUntil(5000) { ui.onAllNodesWithText("实时会话").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(beforeY, first.fetchSemanticsNode().boundsInRoot.top, 2f)
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            ui.onNodeWithText("会話-0").assertIsDisplayed()
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
