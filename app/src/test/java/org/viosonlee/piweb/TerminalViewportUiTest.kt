package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.TerminalScreen
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalViewportUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun tellsRemoteTerminalWhenOnlyTheAndroidViewportHeightChanges() {
        MockWebServer().use { server ->
            val opens = CopyOnWriteArrayList<JSONObject>()
            val sizes = CopyOnWriteArrayList<JSONObject>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"r"}]}""")
                    "terminal.list" -> MockResponse().setBody("[]")
                    "terminal.create" -> MockResponse().setBody("""{"id":"terminal","name":"测试终端"}""")
                    "terminal.attach" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val frame = JSONObject(text)
                            when (frame.optString("kind")) {
                                "open" -> {
                                    opens.add(frame.getJSONObject("input"))
                                    webSocket.send("""{"version":1,"kind":"ready"}""")
                                }
                                "data" -> frame.getJSONObject("data").takeIf { it.optString("type") == "resize" }?.let(sizes::add)
                            }
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                    })
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val height = mutableIntStateOf(590)
            val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    Box(Modifier.fillMaxWidth().height(height.intValue.dp)) {
                        TerminalScreen(client, "p", "w", "/work") {}
                    }
                } } }
            }
            ui.onNodeWithContentDescription("新建终端").performClick()
            ui.waitUntil(7000) { opens.isNotEmpty() && ui.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty() }
            val open = opens.first()
            val before = open.getInt("rows")
            assertTrue(before > 5)
            ui.runOnUiThread { height.intValue = 410 }
            try {
                ui.waitUntil(7000) { sizes.any { it.getInt("rows") <= before - 5 } }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("PTY size did not shrink: open=$open, resize=$sizes", timeout)
            }
            val changed = sizes.last { it.getInt("rows") <= before - 5 }
            assertEquals(open.getInt("cols"), changed.getInt("cols"))
            assertEquals(1, opens.size)
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
