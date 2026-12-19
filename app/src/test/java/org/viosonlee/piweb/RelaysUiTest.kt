package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.SessionsScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h680dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelaysUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun workspaceMenuOpensReadOnlyDocumentsKeepsSelectionOnRefreshAndReturns() {
        fixture(true) { server, requests ->
            open(server)
            await("Status for packet 7")
            ui.onNodeWithText("编辑").assertDoesNotExist()
            ui.onNodeWithText("目录").performClick()
            await("log.md")
            ui.onNodeWithText("log.md").performClick()
            await("Log body 1")
            ui.onNodeWithContentDescription("刷新").performClick()
            await("Log body 2")
            ui.onNodeWithText("Status for packet 7").assertDoesNotExist()
            ui.onNodeWithContentDescription("返回").performClick()
            ui.waitUntil(10000) {
                ui.onAllNodesWithContentDescription("工作区选项").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(requests.all { it.method == "GET" })
            assertEquals(2, requests.count { it.requestUrl?.queryParameter("path") == ".pi-web/relays/packet 7/log.md" })
            render {}
        }
    }

    @Test fun aLateBodyCannotReplaceTheNewlySelectedDocument() {
        val release = CountDownLatch(1)
        val served = CountDownLatch(1)
        fixture(true, release, served) { server, requests ->
            try {
                open(server)
                ui.waitUntil(10000) {
                    requests.any { it.requestUrl?.queryParameter("path") == ".pi-web/relays/packet 7/status.md" }
                }
                ui.onNodeWithText("目录").assertIsEnabled().performClick()
                await("log.md")
                ui.onNodeWithText("log.md").performClick()
                await("Log body 1")
                release.countDown()
                assertTrue(served.await(5, TimeUnit.SECONDS))
                ui.onNodeWithText("Log body 1").assertIsDisplayed()
                ui.onNodeWithText("Status for packet 7").assertDoesNotExist()
            } finally {
                release.countDown()
                render {}
            }
        }
    }

    @Test fun absentPluginDoesNotReadAnyWorkspaceFiles() {
        fixture(false) { server, requests ->
            open(server)
            await("当前机器未启用 Relays 插件")
            assertEquals(listOf("/api/machines/fixture-machine/pi-web-plugins/manifest.json"),
                requests.mapNotNull { it.requestUrl?.encodedPath }.filter { "manifest" in it })
            assertFalse(requests.any { it.requestUrl?.encodedPath?.substringAfterLast('/') in setOf("tree", "file") })
            render {}
        }
    }

    @Test fun currentAndArchivedLabelsOpenOnlyTheirExactWorkspacePackAndPreserveTheTab() {
        val current = "handoffs/%2e%2e + # 中"
        val archived = "history/归档包"
        val opened = AtomicInteger()
        fixture(true, sessions = JSONArray(listOf(
            session("Current", current), session("Archived", archived, archived = true),
            session("Foreign", "handoffs/其他工作区", cwd = "/another"),
            session("Invalid", "~/invalid"),
        )), linkedPackets = setOf(current, archived)) { server, requests ->
            openSessions(server) { opened.incrementAndGet() }
            await("交接包：%2e%2e + # 中 · L1")
            ui.onNodeWithText("交接包：其他工作区 · L1").assertDoesNotExist()
            ui.onNodeWithText("交接包：invalid · L1").assertDoesNotExist()
            ui.onNodeWithText("交接包：%2e%2e + # 中 · L1").performClick()
            await("Linked fixture: $current")
            ui.onNodeWithContentDescription("刷新").performClick()
            ui.waitUntil(10000) { requests.count { it.requestUrl?.queryParameter("path") == "$current/status.md" } == 2 }
            await("Linked fixture: $current")
            ui.onNodeWithContentDescription("返回").performClick()
            ui.waitUntil(10000) { ui.onAllNodes(hasText("已归档") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("已归档").performClick()
            await("交接包：归档包 · L1")
            ui.onNodeWithText("交接包：归档包 · L1").performClick()
            await("Linked fixture: $archived")
            ui.onNodeWithContentDescription("返回").performClick()
            await("交接包：归档包 · L1")
            assertEquals(0, opened.get())
            val files = requests.filter { it.requestUrl?.queryParameter("path") != null }
            assertTrue(requests.all { it.method == "GET" })
            assertEquals(listOf(current, "$current/status.md", current, "$current/status.md", archived, "$archived/status.md"),
                files.map { it.requestUrl?.queryParameter("path") })
            assertTrue(files.all { it.requestUrl?.encodedPath?.startsWith("/api/machines/fixture-machine/projects/p/workspaces/w/") == true })
            render {}
        }
    }

    @Test fun missingExactPacketStaysMissingUntilTheUserChoosesToBrowseAll() {
        fixture(true, sessions = JSONArray(listOf(session("Gone", "history/gone")))) { server, requests ->
            openSessions(server)
            await("交接包：gone · L1")
            ui.onNodeWithText("交接包：gone · L1").performClick()
            await("此会话的交接包已不存在")
            assertEquals(listOf("history/gone"), requests.mapNotNull { it.requestUrl?.queryParameter("path") })
            ui.onNodeWithText("所有交接包").performClick()
            await("Status for packet 7")
            assertEquals(1, requests.count { it.requestUrl?.queryParameter("path") == ".pi-web/relays" })
            render {}
        }
    }

    @Test fun linkRechecksPluginBeforeAnyFilesAndAnAlreadyDisabledPluginShowsNoLabel() {
        val rows = JSONArray(listOf(session("Target", "docs/target")))
        fixture(true, sessions = rows, disableAfterFirstManifest = true) { server, requests ->
            openSessions(server)
            await("交接包：target · L1")
            ui.onNodeWithText("交接包：target · L1").performClick()
            await("当前机器未启用 Relays 插件")
            assertEquals(2, requests.count { it.requestUrl?.encodedPath?.endsWith("/manifest.json") == true })
            assertFalse(requests.any { it.requestUrl?.queryParameter("path") != null })
            render {}
        }
        fixture(false, sessions = rows) { server, requests ->
            openSessions(server)
            await("Target")
            ui.waitUntil(10000) { requests.any { it.requestUrl?.encodedPath?.endsWith("/manifest.json") == true } }
            ui.onNodeWithText("交接包：target · L1").assertDoesNotExist()
            assertFalse(requests.any { it.requestUrl?.queryParameter("path") != null })
            render {}
        }
    }

    private fun session(id: String, path: String, archived: Boolean = false, cwd: String = "/p") =
        JSONObject().put("id", id).put("name", id).put("cwd", cwd).put("archived", archived)
            .put("metadata", JSONObject().put("@jmfederico/pi-relay", JSONObject().put("version", 1)
                .put("packetPath", path).put("relayName", path.substringAfterLast('/')).put("leg", "L1")))

    private fun openSessions(server: MockWebServer, onSession: () -> Unit = {}) {
        val project = Project("p", "项目", "/p")
        val workspace = Workspace("w", "p", "/p", "main", true)
        val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "fixture-cookie"))
            .forMachine("fixture-machine")
        render { SessionsScreen(client, project, workspace, {}, { onSession() }, {}, {}, {}) }
        ui.waitUntil(10000) { ui.onAllNodes(hasContentDescription("工作区选项") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun open(server: MockWebServer) {
        openSessions(server)
        ui.onNodeWithContentDescription("工作区选项").performClick()
        ui.onNodeWithText("交接文档（Relays）").performClick()
    }

    private fun fixture(
        enabled: Boolean,
        releaseStatus: CountDownLatch? = null,
        servedStatus: CountDownLatch? = null,
        sessions: JSONArray = JSONArray(),
        linkedPackets: Set<String> = emptySet(),
        disableAfterFirstManifest: Boolean = false,
        test: (MockWebServer, List<RecordedRequest>) -> Unit,
    ) =
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val logReads = AtomicInteger()
            val manifestReads = AtomicInteger()
            val root = ".pi-web/relays"
            val packet = "$root/packet 7"
            val prefix = "/api/machines/fixture-machine"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = request.requestUrl!!
                    val path = url.queryParameter("path")
                    return when (url.encodedPath) {
                        "$prefix/sessions" -> MockResponse().setBody(sessions.toString())
                        "$prefix/pi-web-plugins/manifest.json" -> {
                            val count = manifestReads.incrementAndGet()
                            MockResponse().setBody(if (enabled && (!disableAfterFirstManifest || count == 1))
                                """{"plugins":[{"id":"relays"}]}""" else """{"plugins":[]}""")
                        }
                        "$prefix/projects/p/workspaces/w/tree" -> when (path) {
                            root -> tree(root, item(root, "packet 7", "directory"))
                            packet -> tree(packet, item(packet, "log.md", "file"), item(packet, "status.md", "file"))
                            else -> if (path != null && path in linkedPackets) tree(path, item(path, "status.md", "file"))
                                else MockResponse().setResponseCode(400).setBody("""{"error":"Path does not exist"}""")
                        }
                        "$prefix/projects/p/workspaces/w/file" -> when (path) {
                            "$packet/status.md" -> {
                                releaseStatus?.await(10, TimeUnit.SECONDS)
                                servedStatus?.countDown()
                                body(path, "Status for packet 7")
                            }
                            "$packet/log.md" -> body(path, "Log body ${logReads.incrementAndGet()}")
                            else -> {
                                val parent = path?.removeSuffix("/status.md")
                                if (path != null && parent in linkedPackets) body(path, "Linked fixture: $parent")
                                else MockResponse().setResponseCode(400)
                            }
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            test(server, requests)
        }

    private fun tree(path: String, vararg entries: JSONObject) = MockResponse().setBody(JSONObject()
        .put("path", path).put("entries", JSONArray(entries.toList())).put("truncated", false).toString())
    private fun item(parent: String, name: String, type: String) =
        JSONObject().put("name", name).put("path", "$parent/$name").put("type", type)
    private fun body(path: String, text: String) = MockResponse().setBody(JSONObject()
        .put("path", path).put("content", text).put("binary", false).put("truncated", false).toString())
    private fun render(content: @Composable () -> Unit) {
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { content() } } } }
    }
    private fun await(label: String) =
        ui.waitUntil(10000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
}
