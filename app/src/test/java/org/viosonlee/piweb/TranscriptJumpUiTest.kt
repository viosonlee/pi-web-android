package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class TranscriptJumpUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun liveJumpDoesNotLoadAllHistoryAndLatestFollowsTheSameGrowingMessage() {
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val sockets = LinkedBlockingQueue<WebSocket>()
            val releaseEarlier = CountDownLatch(1)
            val trace = ChatStartupTestTrace()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    trace.request(request)
                    return when (request.requestUrl!!.pathSegments.last()) {
                        "events" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                trace.mark("fixture WebSocket opened")
                                sockets.add(webSocket)
                            }
                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                            }
                        })
                        "transcript-snapshot" -> {
                            trace.mark("fixture supplied transcript snapshot")
                            MockResponse().setBody(JSONObject().put("page", page(10, 30)).put("seq", 90).toString())
                        }
                        "messages" -> {
                            if (request.requestUrl!!.queryParameter("before") != "10" ||
                                !releaseEarlier.await(20, TimeUnit.SECONDS)
                            ) MockResponse().setResponseCode(504)
                            else MockResponse().setBody(page(0, 10).toString())
                        }
                        "notifications" -> MockResponse().setBody("""{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":0},"dismissThrough":{"order":0,"overflowWatermark":0},"notifications":[]}""")
                        else -> MockResponse().setBody("[]")
                    }
                }
            }
            try {
                open(server, archived = false)
                trace.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitVisible("历史-29") }
                jumpTop()
                waitVisible("历史-10")
                assertTrue(requests.none { it.requestUrl?.pathSegments?.last() == "messages" })

                ui.onNodeWithText("加载较早的消息").performClick()
                ui.waitUntil(5000) { requests.any { it.requestUrl?.queryParameter("before") == "10" } }
                jumpLatest()
                waitVisible("历史-29")
                releaseEarlier.countDown()

                val socket = checkNotNull(sockets.poll(3, TimeUnit.SECONDS))
                assertTrue(socket.send("""{"type":"assistant.start","seq":91,"streamId":"growing","message":{"role":"assistant","content":"流式开始"}}"""))
                waitVisible("流式开始")
                assertTrue(socket.send(delta(92, (1..45).joinToString("\n", prefix = "\n", postfix = "\n第一段末端") { "长正文-$it" })))
                waitVisible("第一段末端")

                jumpTop()
                waitVisible("历史-0")
                assertTrue(socket.send(delta(93, "\n第二段末端")))
                // A later event marks ordered receipt without requiring the newest row to be composed.
                assertTrue(socket.send("""{"type":"session.name","seq":94,"name":"增量已经处理"}"""))
                ui.waitUntil(5000) { ui.onAllNodesWithText("增量已经处理").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("历史-0").assertIsDisplayed()
                jumpLatest()
                waitVisible("第二段末端")

                assertEquals(
                    listOf("10"),
                    requests.filter { it.requestUrl?.pathSegments?.last() == "messages" }
                        .map { it.requestUrl?.queryParameter("before") },
                )
            } finally {
                releaseEarlier.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun archivedJumpsOnlyMoveViewportWithoutOpeningAComposerOrSocket() {
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return if (request.requestUrl!!.pathSegments.last() == "messages" &&
                        request.requestUrl!!.queryParameter("before") == null
                    ) MockResponse().setBody(page(10, 30).toString()) else MockResponse().setResponseCode(404)
                }
            }
            try {
                open(server, archived = true)
                waitVisible("历史-29")
                jumpTop()
                waitVisible("历史-10")
                jumpLatest()
                waitVisible("历史-29")
                ui.onNodeWithText("已归档 · 只读").assertExists()
                ui.onNode(hasSetTextAction()).assertDoesNotExist()
                assertEquals(listOf("messages"), requests.map { it.requestUrl?.pathSegments?.last() })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun archivedJumpToLoadedTopKeepsItsAnchorAcrossHeldRefreshEvenWhenInitialRowsFit() {
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val refreshRequested = CountDownLatch(1)
            val releaseRefresh = CountDownLatch(1)
            val reads = java.util.concurrent.atomic.AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = request.requestUrl!!
                    if (url.pathSegments.last() != "messages" || url.queryParameter("before") != null) {
                        return MockResponse().setResponseCode(404)
                    }
                    return when (reads.incrementAndGet()) {
                        1 -> MockResponse().setBody(page(27, 30).toString())
                        2 -> {
                            refreshRequested.countDown()
                            if (!releaseRefresh.await(15, TimeUnit.SECONDS)) MockResponse().setResponseCode(504)
                            else MockResponse().setBody(page(0, 50, total = 50).toString())
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            try {
                open(server, archived = true)
                waitVisible("历史-29")
                waitVisible("历史-27")
                ui.onNodeWithContentDescription("刷新").performClick()
                // Keep Compose/Robolectric advancing while the request is started.
                ui.waitUntil(7000) { refreshRequested.count == 0L }
                assertEquals(2, reads.get())

                // The first tail is shorter than the viewport: geometry alone reports
                // bottom, but the explicit top action selects the reading position.
                jumpTop()
                ui.waitForIdle()
                val anchor = ui.onNodeWithText("历史-27")
                val y = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
                ui.onNodeWithText("加载较早的消息").assertIsNotEnabled()

                releaseRefresh.countDown()
                ui.waitUntil(5000) { ui.onAllNodesWithText("加载较早的消息").fetchSemanticsNodes().isEmpty() }
                assertEquals(y, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 2f)

                jumpLatest()
                waitVisible("历史-49")
                assertEquals(2, reads.get())
                assertEquals(listOf("messages", "messages"), requests.map { it.requestUrl?.pathSegments?.last() })
            } finally {
                releaseRefresh.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    private fun open(server: MockWebServer, archived: Boolean) {
        val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=test"))
        val session = SessionInfo("s", "/work", "测试长会话标题".repeat(9), "", "", 30, "", archived)
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { ChatScreen(client, session, {}) } } } }
    }

    private fun jumpTop() = ui.onNodeWithContentDescription("跳到已加载历史顶部").assertIsDisplayed().performClick()
    private fun jumpLatest() = ui.onNodeWithContentDescription("跳到最新消息").assertIsDisplayed().performClick()

    private fun waitVisible(text: String) {
        ui.waitUntil(5000) {
            ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(text).isDisplayed()
        }
    }

    private fun page(from: Int, end: Int, total: Int = 30): JSONObject {
        val rows = JSONArray()
        for (index in from until end) {
            rows.put(JSONObject().put("role", "user").put("entryId", "e$index").put("content", "历史-$index"))
        }
        return JSONObject().put("start", from).put("total", total).put("messages", rows)
    }

    private fun delta(seq: Int, text: String): String = JSONObject()
        .put("type", "assistant.delta").put("seq", seq).put("streamId", "growing").put("text", text).toString()
}
