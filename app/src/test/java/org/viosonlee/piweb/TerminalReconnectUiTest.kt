package org.viosonlee.piweb

import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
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
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.TerminalDirectInputView
import org.viosonlee.piweb.ui.TerminalScreen
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalReconnectUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun reconnectsSameTerminalOnceAndReplacesReplayWithoutResendingInput() {
        MockWebServer().use { server ->
            val runs = AtomicInteger()
            val sockets = LinkedBlockingQueue<WebSocket>()
            val openedIds = CopyOnWriteArrayList<String>()
            val receivedInput = LinkedBlockingQueue<Pair<Int, String>>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> manifest()
                    "terminal.list" -> terminalList(false)
                    "terminal.attach" -> {
                        val run = runs.incrementAndGet()
                        socket(
                            onOpen = { sockets.add(it) },
                            onFrame = { webSocket, frame ->
                                when (frame.optString("kind")) {
                                    "open" -> {
                                        openedIds.add(frame.getJSONObject("input").getString("terminalId"))
                                        if (run == 2) webSocket.send(output("origin-output", replay = true))
                                        webSocket.send(READY)
                                        if (run > 1) webSocket.send(output("-after-reconnect"))
                                    }
                                    "data" -> frame.getJSONObject("data").also { data ->
                                        if (data.optString("type") == "input") receivedInput.add(run to data.getString("data"))
                                    }
                                }
                            },
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            render(server)
            // This fault-injection test deliberately begins after a confirmed first attach.
            // Separate handshake, initial render and reconnect so the failing phase is identifiable.
            awaitTerminalPhase("首连接就绪", "已连接", openedIds)
            val first = checkNotNull(sockets.poll(2, TimeUnit.SECONDS)) { "First mock socket not opened" }
            assertEquals(listOf("same-terminal"), openedIds.toList())
            assertTrue(first.send(output("origin-output")))
            awaitTerminalPhase("首段输出", "origin-output", openedIds)
            ui.onNode(hasSetTextAction()).performTextInput("first-input")
            ui.onNodeWithText("发送").assertIsEnabled().performClick()
            assertEquals(1 to "first-input\r", receivedInput.poll(2, TimeUnit.SECONDS))
            ui.onNode(hasSetTextAction()).performTextInput("unsent-draft")
            first.close(1011, "fixture network interruption")
            awaitTerminalPhase("重连回放和实时输出", "origin-output-after-reconnect", openedIds)
            assertEquals(listOf("same-terminal", "same-terminal"), openedIds.toList())
            ui.onNodeWithText("unsent-draft").assertExists()
            assertNull(receivedInput.poll(300, TimeUnit.MILLISECONDS))
            ui.onNodeWithText("发送").assertIsEnabled().performClick()
            assertEquals(2 to "unsent-draft\r", receivedInput.poll(2, TimeUnit.SECONDS))
            dispose()
        }
    }

    @Test fun cleanCloseChecksTheCatalogAndDoesNotReattachAnExitedTerminal() {
        MockWebServer().use { server ->
            val ended = AtomicBoolean(false)
            val listed = AtomicInteger()
            val sockets = LinkedBlockingQueue<WebSocket>()
            val opened = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> manifest()
                    "terminal.list" -> { listed.incrementAndGet(); terminalList(ended.get()) }
                    "terminal.attach" -> {
                        opened.incrementAndGet()
                        socket(onOpen = { sockets.add(it) }, onFrame = { webSocket, frame ->
                            if (frame.optString("kind") == "open") {
                                webSocket.send(READY)
                                webSocket.send(output("first-ready-output"))
                            }
                        })
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            render(server)
            waitText("已连接")
            waitText("first-ready-output")
            ended.set(true)
            checkNotNull(sockets.poll(2, TimeUnit.SECONDS)).close(1000, "")
            waitText("已结束")
            assertEquals(2, listed.get())
            assertEquals(1, opened.get())
            dispose()
        }
    }

    @Test fun copyViewFreezesOutputUntilRefreshAndCopiesOnlyTheSnapshot() {
        MockWebServer().use { server ->
            val sockets = LinkedBlockingQueue<WebSocket>()
            val replies = LinkedBlockingQueue<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> manifest()
                    "terminal.list" -> terminalList(false)
                    "terminal.attach" -> socket(onOpen = { sockets.add(it) }, onFrame = { webSocket, frame ->
                        if (frame.optString("kind") == "open") {
                            webSocket.send(READY)
                            webSocket.send(output("copy-frozen"))
                        } else if (frame.optString("kind") == "data") {
                            val data = frame.getJSONObject("data")
                            if (data.optString("type") == "input") replies.add(data.getString("data"))
                        }
                    })
                    else -> MockResponse().setResponseCode(404)
                }
            }
            render(server)
            waitText("copy-frozen")
            ui.onNodeWithText("选择复制").performClick()
            waitText("复制全部")
            val socket = checkNotNull(sockets.poll(2, TimeUnit.SECONDS))
            socket.send(output("-live\u001b[6n"))
            assertNull(replies.poll(350, TimeUnit.MILLISECONDS))
            ui.onNodeWithText("复制全部").performClick()
            val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
            assertEquals("copy-frozen", clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
            ui.onNodeWithText("刷新快照").performClick()
            waitText("copy-frozen-live")
            assertNull(replies.poll(200, TimeUnit.MILLISECONDS))
            ui.onNodeWithText("完成复制").performClick()
            waitText("选择复制")
            waitText("copy-frozen-live")
            socket.send(output("\u001b[6n"))
            ui.waitUntil(6000) { replies.peek() != null }
            assertTrue(checkNotNull(replies.poll()).endsWith("R"))
            dispose()
        }
    }

    @Test fun directImeAndPasteStayScopedToReadyOutputAndBracketedMode() {
        MockWebServer().use { server ->
            val sockets = LinkedBlockingQueue<WebSocket>()
            val inputPackets = LinkedBlockingQueue<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> manifest()
                    "terminal.list" -> terminalList(false)
                    "terminal.attach" -> socket(onOpen = { sockets.add(it) }, onFrame = { websocket, frame ->
                        if (frame.optString("kind") == "open") {
                            websocket.send(READY)
                            websocket.send(output("replay-only").let {
                                val outer = JSONObject(it)
                                outer.getJSONObject("data").put("replay", true).put("replayComplete", false)
                                outer.toString()
                            })
                        } else {
                            val data = frame.getJSONObject("data")
                            if (data.optString("type") == "input") inputPackets.add(data.getString("data"))
                        }
                    })
                    else -> MockResponse().setResponseCode(404)
                }
            }
            render(server)
            waitText("replay-only")
            ui.onNodeWithText("直接输入").performClick()
            ui.waitForIdle()
            val ime = ui.runOnUiThread {
                checkNotNull(findDirectInput(ui.activity.window.decorView)).onCreateInputConnection(EditorInfo())!!
            }
            ui.runOnUiThread { assertFalse(ime.commitText("should not leave replay", 1)) }
            assertNull(inputPackets.poll(200, TimeUnit.MILLISECONDS))
            val websocket = checkNotNull(sockets.poll(2, TimeUnit.SECONDS))
            websocket.send(output("", replay = true))
            websocket.send(output("-live\u001b[?2004h"))
            waitText("replay-only-live")
            ui.runOnUiThread {
                assertTrue(ime.setComposingText("nihon", 1))
                assertTrue(ime.commitText("日本", 1))
                assertTrue(ime.finishComposingText())
                ui.activity.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("fixture", "a\n文"))
            }
            assertEquals("日本", inputPackets.poll(2, TimeUnit.SECONDS))
            ui.onNodeWithText("粘贴").performClick()
            assertEquals("\u001b[200~a\r文\u001b[201~", inputPackets.poll(2, TimeUnit.SECONDS))
            ui.onNodeWithText("命令输入").performClick()
            ui.waitForIdle()
            ui.runOnUiThread { assertFalse(ime.commitText("late", 1)) }
            assertNull(inputPackets.poll(200, TimeUnit.MILLISECONDS))
            dispose()
        }
    }

    private fun findDirectInput(view: View): TerminalDirectInputView? {
        if (view is TerminalDirectInputView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findDirectInput(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun render(server: MockWebServer) {
        val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { TerminalScreen(client, "p", "w", "/work") {} } } } }
    }

    private fun dispose() { ui.runOnUiThread { ui.activity.setContent {} } }

    private fun waitText(value: String) = ui.waitUntil(8000) {
        ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitTerminalPhase(stage: String, value: String, attached: List<String>) {
        try {
            waitText(value)
        } catch (e: Throwable) {
            throw AssertionError("$stage: expected $value; fixture received open for $attached", e)
        }
    }

    private fun manifest() = MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"r"}]}""")

    private fun terminalList(ended: Boolean) =
        MockResponse().setBody("""[{"id":"same-terminal","name":"fixture","exited":$ended}]""")

    private fun socket(onOpen: (WebSocket) -> Unit, onFrame: (WebSocket, JSONObject) -> Unit) =
        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)
            override fun onMessage(webSocket: WebSocket, text: String) = onFrame(webSocket, JSONObject(text))
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        })

    private fun output(text: String, replay: Boolean = false) =
        JSONObject().put("version", 1).put("kind", "data").put("data",
            JSONObject().put("type", "output").put("data", text).put("replay", replay)
                .apply { if (replay) put("replayComplete", true) },
        ).toString()

    private companion object { const val READY = """{"version":1,"kind":"ready"}""" }
}
