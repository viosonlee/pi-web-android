package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.semantics.SemanticsActions
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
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

    @Test fun periodicRefreshWithStalledOptionalReadKeepsNavigationAndSystemBackEnabled() {
        verifyNavigationDuringRefresh(stallInitialRead = false)
    }

    @Test fun initialRefreshWithStalledOptionalReadAllowsHeaderBack() {
        verifyNavigationDuringRefresh(stallInitialRead = true)
    }

    private fun verifyNavigationDuringRefresh(stallInitialRead: Boolean) {
        MockWebServer().use { server ->
            val pinReads = AtomicInteger()
            val opened = AtomicInteger()
            val filesOpened = AtomicInteger()
            val wentBack = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" && request.method == "POST" ->
                        MockResponse().setBody("""{"id":"new","cwd":"/work","name":"新会话"}""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" ->
                        MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"仍可打开的会话","persisted":true}]""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/navigation/projects/p/workspaces/w/session-pins" -> {
                        val read = pinReads.incrementAndGet()
                        if (stallInitialRead || read >= 2) MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                        else MockResponse().setBody("""{"ids":[],"revision":1}""")
                    }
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
                        Workspace("w", "p", "/work", "main", true),
                        { wentBack.incrementAndGet() }, { opened.incrementAndGet() }, {},
                        { filesOpened.incrementAndGet() }, {})
                } } }
            }
            try {
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText("仍可打开的会话").fetchSemanticsNodes().isNotEmpty()
                }
                if (!stallInitialRead) ui.waitUntil(20_000) { pinReads.get() >= 2 }
                // Prove a read is actually pending, rather than testing only the idle interval.
                ui.onNodeWithContentDescription("刷新").assertIsNotEnabled()
                ui.onNodeWithText("仍可打开的会话").performClick()
                assertEquals(1, opened.get())
                ui.onNodeWithText("文件").assertIsEnabled().performClick()
                assertEquals(1, filesOpened.get())
                ui.onNodeWithText("终端").assertIsEnabled()
                val create = ui.onNode(hasClickAction() and hasAnyDescendant(hasText("新建会话")),
                    useUnmergedTree = true)
                create.assertIsEnabled()
                if (stallInitialRead) {
                    // A foreground mutation cancels the old read and promptly releases refresh state.
                    create.performClick()
                    ui.waitUntil(5000) {
                        opened.get() == 2 && ui.onAllNodes(hasContentDescription("刷新") and isEnabled())
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    ui.onNodeWithContentDescription("刷新").performClick()
                    ui.waitUntil(5000) { pinReads.get() >= 2 }
                } else {
                    // STOP/START must cancel the socket and immediately start another read.
                    ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                    ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                    ui.waitUntil(5000) { pinReads.get() >= 3 }
                }
                ui.onNodeWithContentDescription("刷新").assertIsNotEnabled()
                ui.onNodeWithText("已归档").assertIsEnabled().performClick().assertIsSelected()
                ui.onNodeWithText("会话").performClick()
                ui.onNodeWithText("仍可打开的会话").assertExists()
                if (stallInitialRead) ui.onNodeWithContentDescription("返回").performClick()
                else ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
                assertEquals(1, wentBack.get())
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun refreshCanceledByMutationInTheSameUiTurnDoesNotRemainStuck() {
        MockWebServer().use { server ->
            val opened = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" && request.method == "POST" ->
                        MockResponse().setBody("""{"id":"new","cwd":"/work","name":"新会话"}""")
                    request.requestUrl?.encodedPath == "/api/machines/remote/sessions" ->
                        MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"调度样例","persisted":true}]""")
                    request.requestUrl?.encodedPath?.endsWith("/session-pins") == true ->
                        MockResponse().setBody("""{"ids":[],"revision":1}""")
                    request.requestUrl?.encodedPath?.endsWith("/sessions/unread") == true ->
                        MockResponse().setBody("""{"catalogId":"epoch","catalogRevision":1,"sessions":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("remote")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    SessionsScreen(client, Project("p", "项目", "/work"),
                        Workspace("w", "p", "/work", "main", true), {}, { opened.incrementAndGet() }, {}, {}, {})
                } } }
            }
            try {
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText("调度样例").fetchSemanticsNodes().isNotEmpty() &&
                        ui.onAllNodes(hasContentDescription("刷新") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                val reload = checkNotNull(ui.onNodeWithContentDescription("刷新").fetchSemanticsNode()
                    .config[SemanticsActions.OnClick].action)
                val create = checkNotNull(ui.onNode(hasClickAction() and hasAnyDescendant(hasText("新建会话")),
                    useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                // Invoke both real UI actions before the main dispatcher can start a queued launch.
                ui.runOnUiThread { reload(); create() }
                ui.waitUntil(5000) {
                    opened.get() == 1 && ui.onAllNodes(hasContentDescription("刷新") and isEnabled())
                        .fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithContentDescription("刷新").performClick()
                ui.waitUntil(5000) {
                    ui.onAllNodes(hasContentDescription("刷新") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("调度样例").assertExists()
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
