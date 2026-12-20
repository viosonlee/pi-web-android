package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.viosonlee.piweb.ui.TerminalScreen
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RememberedTerminalUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun attachesOnlyTheRememberedTerminalEvenWhenAnotherIsFirst() =
        withTerminalList("""[{"id":"other","name":"另一终端"},{"id":"target","name":"上次的终端"}]""") { paths, ids ->
            ui.waitUntil(7000) { ids.isNotEmpty() && ui.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf("target"), ids)
            assertEquals(1, paths.count { it == "terminal.attach" })
            assertTrue(paths.none { it == "terminal.create" })
        }

    @Test fun missingOrAmbiguousSavedTerminalNeverAttachesAnother() {
        for (rows in listOf(
            """[{"id":"other","name":"另一终端"}]""",
            """[{"id":"target","name":"重复一"},{"id":"target","name":"重复二"}]""",
        )) withTerminalList(rows) { paths, ids ->
            ui.waitUntil(7000) {
                ui.onAllNodesWithText("上次的终端已不可用，请重新选择").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(ids.isEmpty())
            assertTrue(paths.none { it == "terminal.attach" || it == "terminal.create" })
        }
    }

    @Test fun userCanExplicitlyChooseAnExistingTerminalAfterASavedOneDisappears() =
        withTerminalList("""[{"id":"other","name":"另一终端"}]""") { paths, ids ->
            ui.waitUntil(7000) {
                ui.onAllNodesWithText("上次的终端已不可用，请重新选择").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(ids.isEmpty())
            ui.onNodeWithContentDescription("切换终端").performClick()
            ui.onNodeWithText("另一终端").performClick()
            ui.waitUntil(7000) { ids.isNotEmpty() }
            assertEquals(listOf("other"), ids)
            assertEquals(1, paths.count { it == "terminal.attach" })
        }

    @Test fun actualAppRestoresTheSelectedTabRatherThanTheFirstTabOnRecreation() {
        MockWebServer().use { server ->
            val paths = CopyOnWriteArrayList<String>()
            val ids = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl?.encodedPath.orEmpty()
                    paths += path
                    return when {
                        path == "/api/machines" -> MockResponse().setBody("""{"machines":[]}""")
                        path == "/api/machines/local/projects" ->
                            MockResponse().setBody("""[{"id":"p","name":"夹具项目","path":"/work"}]""")
                        path == "/api/machines/local/projects/p/workspaces" ->
                            MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true,"label":"夹具目录"}]}""")
                        path.endsWith("/manifest.json") ->
                            MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"fixture"}]}""")
                        path.endsWith("/terminal.list") ->
                            MockResponse().setBody("""[{"id":"other","name":"默认终端"},{"id":"target","name":"指定终端"}]""")
                        path.endsWith("/terminal.attach") -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val frame = JSONObject(text)
                                if (frame.optString("kind") == "open") {
                                    ids += frame.getJSONObject("input").getString("terminalId")
                                    webSocket.send("""{"version":1,"kind":"ready"}""")
                                }
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                            }
                        })
                        else -> MockResponse().setBody("[]")
                    }
                }
            }
            val prefs = ui.activity.getSharedPreferences("servers", android.content.Context.MODE_PRIVATE)
            val updates = ui.activity.applicationContext.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
            try {
                // Make this Activity fixture fully local; update checks have their own tests.
                assertTrue(updates.edit().clear().putString("url", "").commit())
                assertTrue(prefs.edit().clear().putString("baseUrl", server.url("/").toString().trimEnd('/'))
                    .putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", java.util.UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                ui.waitUntil(8000) { ui.onAllNodesWithText("夹具目录 · 主工作区").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("夹具目录 · 主工作区").performClick()
                val terminalEntry = hasText("终端") and hasClickAction() and isEnabled()
                ui.waitUntil(8000) { ui.onAllNodes(terminalEntry).fetchSemanticsNodes().size == 1 }
                ui.onNode(terminalEntry).assertIsEnabled().performClick()
                try {
                    ui.waitUntil(8000) { ids.isNotEmpty() && ui.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty() }
                } catch (error: ComposeTimeoutException) {
                    throw AssertionError("Terminal entry did not connect: paths=$paths ids=$ids root=" +
                        ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4), error)
                }
                assertEquals(listOf("other"), ids.toList())
                ui.onNodeWithContentDescription("切换终端").performClick()
                ui.onNodeWithText("指定终端").performClick()
                ui.waitUntil(8000) {
                    ids == listOf("other", "target") &&
                        ui.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("指定终端").assertIsDisplayed()
                ui.waitForIdle()

                ui.activityRule.scenario.recreate()
                try {
                    ui.waitUntil(10000) {
                        // Synchronize the recreated Compose UI even before the socket records its open.
                        val ready = ui.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty()
                        ready && ids.size >= 3
                    }
                } catch (error: ComposeTimeoutException) {
                    throw AssertionError("Restoring selected terminal did not connect: paths=$paths ids=$ids root=" +
                        ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 5), error)
                }
                assertEquals(listOf("other", "target", "target"), ids.toList())
                assertTrue(paths.none { it.endsWith("/terminal.create") })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
                updates.edit().clear().commit()
            }
        }
    }

    private fun withTerminalList(rows: String, test: (List<String>, List<String>) -> Unit) {
        MockWebServer().use { server ->
            val paths = CopyOnWriteArrayList<String>()
            val ids = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val endpoint = request.requestUrl?.pathSegments?.lastOrNull().orEmpty()
                    paths += endpoint
                    return when (endpoint) {
                        "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"fixture"}]}""")
                        "terminal.list" -> MockResponse().setBody(rows)
                        "terminal.attach" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val frame = JSONObject(text)
                                if (frame.optString("kind") == "open") {
                                    ids += frame.getJSONObject("input").getString("terminalId")
                                    webSocket.send("""{"version":1,"kind":"ready"}""")
                                }
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                            }
                        })
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            try {
                ui.runOnUiThread {
                    ui.activity.setContent { PiWebTheme { Surface {
                        TerminalScreen(client, "p", "w", "/work", initialTerminalId = "target",
                            initialTerminalMissingLabel = "上次的终端已不可用，请重新选择") {}
                    } } }
                }
                test(paths, ids)
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
            }
        }
    }
}
