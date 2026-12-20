package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.SessionsScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionCatalogRefreshUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun agentChildSessionsAreGroupedAndCanBeExpanded() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" -> MockResponse().setBody("""[
                        {"id":"root","cwd":"/work","path":"/sessions/root.jsonl","name":"根会话样例","persisted":true},
                        {"id":"child","cwd":"/work","path":"/sessions/child.jsonl","parentSessionPath":"/sessions/root.jsonl","agentSubsession":true,"name":"Agent 子会话","persisted":true}
                    ]""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/navigation/projects/p/workspaces/w/session-pins" ->
                        MockResponse().setBody("""{"ids":[],"revision":1}""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions/unread" ->
                        MockResponse().setBody("""{"catalogId":"epoch","catalogRevision":1,"sessions":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("remote")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    SessionsScreen(client, Project("p", "项目", "/work"),
                        Workspace("w", "p", "/work", "main", true), {}, {}, {}, {}, {})
                } } }
            }
            try {
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText("根会话样例").fetchSemanticsNodes().isNotEmpty() &&
                        ui.onAllNodesWithContentDescription("展开子会话").fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("主会话").assertExists()
                ui.onNodeWithText("子会话").assertDoesNotExist()
                ui.onNodeWithContentDescription("展开子会话").performClick()
                ui.onNodeWithText("Agent 子会话").assertExists()
                ui.onNodeWithText("子会话 · 根会话样例").assertExists()
                ui.onNodeWithContentDescription("收起子会话").performClick()
                ui.onNodeWithText("Agent 子会话").assertDoesNotExist()
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun visibleCatalogRefreshesAgainstServerAgain() {
        MockWebServer().use { server ->
            val catalogReads = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" -> {
                        catalogReads.incrementAndGet()
                        MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"同步样例","persisted":true}]""")
                    }
                    request.requestUrl?.encodedPath == "/api/machines/remote/navigation/projects/p/workspaces/w/session-pins" ->
                        MockResponse().setBody("""{"ids":[],"revision":1}""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions/unread" ->
                        MockResponse().setBody("""{"catalogId":"epoch","catalogRevision":1,"sessions":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("remote")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    SessionsScreen(client, Project("p", "项目", "/work"),
                        Workspace("w", "p", "/work", "main", true), {}, {}, {}, {}, {})
                } } }
            }
            try {
                ui.waitUntil(7000) { catalogReads.get() >= 1 }
                ui.waitUntil(20_000) { catalogReads.get() >= 2 }
                assertTrue(catalogReads.get() >= 2)
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }
}
