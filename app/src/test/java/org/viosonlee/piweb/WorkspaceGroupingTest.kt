package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.SessionsScreen
import org.viosonlee.piweb.ui.WorkspaceRemovalStatusCard
import org.viosonlee.piweb.api.WorkspaceRemovalRun
import org.viosonlee.piweb.api.WorkspaceRemovalStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class WorkspaceGroupingTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun nestedWorkspaceOpensUsingItsOwningProjectAndActualId() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" ->
                        MockResponse().setBody("""[{"id":"p","name":"项目甲","path":"/repo"}]""")
                    "/api/machines/local/projects/p/workspaces" -> MockResponse().setBody(
                        """{"workspaces":[{"id":"home","projectId":"p","label":"main","path":"/repo","isMain":true},{"id":"branch","projectId":"p","label":"试验分支","path":"/repo-branch"}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val selected = AtomicReference<Pair<String, String>>()
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread {
                ui.activity.setContent {
                    PiWebTheme {
                        Surface {
                            ProjectsScreen(client, client, "服务", {}, {}, { p, w -> selected.set(p.id to w.id) }, {})
                        }
                    }
                }
            }
            ui.waitUntil(7000) { ui.onAllNodesWithText("试验分支").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("项目甲").assertExists()
            ui.onNodeWithText("工作区").assertExists()
            ui.onNodeWithText("试验分支").performClick()
            assertEquals("p" to "branch", selected.get())
        }
    }

    @Test fun malformedListingRowCannotOpenSessionsOrTrustTheCoercedPath() {
        MockWebServer().use { server ->
            val opened = AtomicReference<String>()
            val writes = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method != "GET") writes.incrementAndGet()
                    return when (request.path) {
                        "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                        "/api/machines/local/projects" -> MockResponse().setBody("""[{"id":"p","name":"项目甲","path":"/repo"}]""")
                        "/api/machines/local/projects/p/workspaces" -> MockResponse().setBody("""
                            {"workspaces":[
                              {"id":"bad","label":"畸形条目","path":42,"isMain":"true"},
                              {"id":"good","projectId":"p","label":"正常目录","path":"/repo","isMain":false}
                            ]}""".trimIndent())
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    ProjectsScreen(client, client, "服务", {}, {}, { _, w -> opened.set(w.id) }, {})
                } } }
            }
            try {
                val message = "此工作区的身份或路径未核实，无法打开。"
                ui.waitUntil(7000) { ui.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("畸形条目").assertDoesNotExist()
                ui.onNodeWithText("42").assertDoesNotExist()
                assertNull(opened.get())
                ui.onNodeWithText("正常目录").performClick()
                assertEquals("good", opened.get())
                assertEquals(0, writes.get())
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    @Test fun sessionsEntryDoesNotFetchCatalogForAnUnverifiedWorkspace() {
        MockWebServer().use { server ->
            val calls = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    calls.incrementAndGet()
                    return MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val project = Project("p", "项目甲", "/repo")
            val workspace = Workspace("w", "p", "42", "畸形条目", false, routeIdentityVerified = false)
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    SessionsScreen(client, project, workspace, {}, {}, {}, {}, {})
                } } }
            }
            try {
                ui.onNodeWithText("此工作区的身份或路径未核实，无法打开。").assertExists()
                ui.waitForIdle()
                assertEquals(0, calls.get())
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    @Test fun removalOutputDoesNotQueryTerminalForAnUnverifiedExecutionWorkspace() {
        MockWebServer().use { server ->
            val reads = AtomicInteger()
            val posts = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method == "GET" && request.path == "/api/machines/local/projects/p/workspaces") {
                        reads.incrementAndGet()
                        return MockResponse().setBody(
                            """{"workspaces":[{"id":"main","projectId":"p","path":42,"label":"Bad","isMain":true}]}""",
                        )
                    }
                    if (request.method == "POST") posts.incrementAndGet()
                    return MockResponse().setResponseCode(404)
                }
            }
            val outputOpened = AtomicBoolean()
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val run = WorkspaceRemovalRun("r", WorkspaceRemovalStatus.SUCCEEDED, "local", "p", "main",
                "t", "removed", "/removed", 0, "/orig")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    WorkspaceRemovalStatusCard(client, run, onUpdate = {}, onOutput = { outputOpened.set(true) }, onDismiss = {})
                } } }
            }
            try {
                ui.onNodeWithText("查看输出").performClick()
                ui.waitUntil(7000) { ui.onAllNodesWithText("执行任务的工作区已不可用").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(1, reads.get())
                assertEquals(0, posts.get())
                assertEquals(false, outputOpened.get())
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    @Test fun checksRemovalOnceWithoutRepeatingItAndReloadsAfterSuccess() {
        MockWebServer().use { server ->
            val deletes = AtomicInteger()
            val statusChecks = AtomicInteger()
            val removed = AtomicBoolean()
            fun reply(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            fun run(status: String) = """{"id":"run","projectId":"p","workspaceId":"main","terminalId":"term","origin":"core","status":"$status","metadata":{"pi.operation":"workspace.delete","target.workspaceId":"linked","target.workspacePath":"/linked"}}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> reply("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> reply("""[{"id":"p","name":"样本项目","path":"/repo"}]""")
                    "/api/machines/local/projects/p/workspaces" -> {
                        val main = """{"id":"main","projectId":"p","path":"/repo","isMain":true}"""
                        val linked = """,{"id":"linked","projectId":"p","label":"待移除工作区","path":"/linked","isMain":false,"provider":{"pluginId":"git","capabilities":{"remove":true}},"removal":{"precondition":"fixture","actionLabel":"Remove","confirmation":"Remove this fixture?"}}"""
                        reply("""{"workspaces":[$main${if (removed.get()) "" else linked}]}""")
                    }
                    "/api/machines/local/projects/p/workspaces/linked" -> {
                        check(request.method == "DELETE")
                        deletes.incrementAndGet()
                        reply(run("running"))
                    }
                    "/pi-web-plugins/manifest.json" -> reply("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"fixture-r"}]}""")
                    "/api/paired-plugin-backends/pi-web.terminal/projects/p/workspaces/main/terminal.list-runs" -> {
                        check(request.method == "POST")
                        val input = org.json.JSONObject(request.body.readUtf8()).getJSONObject("input")
                        // Automatic discovery is read-only. Only a check for this receipt may finish it.
                        if (!input.has("terminalId")) reply("[]") else {
                            check(input.getString("terminalId") == "term")
                            statusChecks.incrementAndGet()
                            removed.set(true)
                            reply("[${run("succeeded")}]")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            fun await(label: String) =
                ui.waitUntil(7000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    ProjectsScreen(client, client, "服务", {}, {}, { _, _ -> }, {})
                } } }
            }
            await("待移除工作区")
            ui.onNodeWithText("移除").performClick()
            await("确认移除")
            assertEquals(0, deletes.get())
            ui.onNodeWithText("确认移除").performClick()
            await("移除任务执行中")
            ui.onNodeWithText("待移除工作区").assertExists()
            ui.onNodeWithText("查询移除状态").performClick()
            await("服务器报告移除成功")
            ui.waitUntil(7000) { ui.onAllNodesWithText("待移除工作区").fetchSemanticsNodes().isEmpty() }
            assertEquals(1, deletes.get())
            assertEquals(1, statusChecks.get())
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
    @Test fun manualRemovalHistoryRefreshesWorkspaceBeforeAnyTerminalRequest() {
        MockWebServer().use { server ->
            val projectReads = AtomicInteger()
            val terminalRequests = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> MockResponse().setBody("""[{"id":"p","name":"目标","path":"/repo"}]""")
                    "/api/machines/local/projects/p/workspaces" -> {
                        val path = if (projectReads.incrementAndGet() == 1) "\"/orig\"" else "42"
                        MockResponse().setBody("""{"workspaces":[{"id":"main","projectId":"p","path":$path,"isMain":true}]}""")
                    }
                    else -> {
                        if (request.method == "POST") terminalRequests.incrementAndGet()
                        MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ProjectsScreen(client, client, "服务", {}, {}, { _, _ -> }, {})
            } } } }
            try {
                ui.waitUntil(7000) { ui.onAllNodesWithText("/orig").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("移除记录").performClick()
                ui.waitUntil(7000) { ui.onAllNodesWithText("没有移除记录").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(2, projectReads.get())
                assertEquals(0, terminalRequests.get())
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    @Test fun recoveredOutputIsRecheckedAtEachRequestBoundary() {
        for (moveBeforeStatus in listOf(true, false)) MockWebServer().use { server ->
            val reads = AtomicInteger()
            val statusRequest = AtomicInteger()
            val listRequests = AtomicInteger()
            val run = """{"id":"run","projectId":"p","workspaceId":"main","terminalId":"term","origin":"core","status":"succeeded","createdAt":"2026-12-20T05:30:00Z","metadata":{"pi.operation":"workspace.delete","target.workspaceId":"linked","target.workspacePath":"/linked"}}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (val path = request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> MockResponse().setBody("""[{"id":"p","name":"目标","path":"/repo"}]""")
                    "/api/machines/local/projects/p/workspaces" -> {
                        val step = reads.incrementAndGet()
                        val value = when {
                            step <= 2 -> "\"/orig\""
                            moveBeforeStatus -> "\"/moved\""
                            statusRequest.get() > 0 -> "42"
                            else -> "\"/orig\""
                        }
                        MockResponse().setBody("""{"workspaces":[{"id":"main","projectId":"p","path":$value,"isMain":true}]}""")
                    }
                    "/pi-web-plugins/manifest.json" ->
                        MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"fixture-r"}]}""")
                    else -> when {
                        path?.endsWith("/terminal.list-runs") == true -> {
                            if (org.json.JSONObject(request.body.readUtf8()).getJSONObject("input").has("terminalId")) {
                                statusRequest.incrementAndGet()
                            }
                            MockResponse().setBody("[$run]")
                        }
                        path?.endsWith("/terminal.list") == true -> {
                            listRequests.incrementAndGet()
                            MockResponse().setBody("[]")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ProjectsScreen(client, client, "服务", {}, {}, { _, _ -> }, {})
            } } } }
            try {
                ui.waitUntil(7000) { ui.onAllNodesWithText("移除记录").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("移除记录").performClick()
                ui.waitUntil(7000) { ui.onAllNodesWithText("查看输出").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("查看输出").performClick()
                ui.waitUntil(7000) { ui.onAllNodesWithText("执行任务的工作区已不可用").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(if (moveBeforeStatus) 3 else 4, reads.get())
                assertEquals(if (moveBeforeStatus) 0 else 1, statusRequest.get())
                assertEquals(0, listRequests.get())
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }
    @Test fun staleRemovalHistoryCannotQueryOrRepopulateAfterNewRefresh() {
        MockWebServer().use { server ->
            val reads = AtomicInteger()
            val terminalCalls = AtomicInteger()
            val releaseOld = CountDownLatch(1)
            val oldReturned = CountDownLatch(1)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> MockResponse().setBody("""[{"id":"p","name":"目标","path":"/repo"}]""")
                    "/api/machines/local/projects/p/workspaces" -> {
                        val original = """{"workspaces":[{"id":"main","projectId":"p","path":"/orig","isMain":true}]}"""
                        when (reads.incrementAndGet()) {
                            1 -> MockResponse().setBody(original)
                            2 -> {
                                releaseOld.await(12, TimeUnit.SECONDS)
                                oldReturned.countDown()
                                MockResponse().setBody(original)
                            }
                            else -> MockResponse().setBody(
                                """{"workspaces":[{"id":"main","projectId":"p","path":42,"isMain":true}]}""",
                            )
                        }
                    }
                    else -> {
                        if (request.path?.contains("terminal") == true) terminalCalls.incrementAndGet()
                        MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ProjectsScreen(client, client, "服务", {}, {}, { _, _ -> }, {})
            } } } }
            try {
                ui.waitUntil(7000) { ui.onAllNodesWithText("移除记录").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("移除记录").performClick()
                ui.waitUntil(7000) { reads.get() == 2 }
                ui.onNodeWithText("移除记录").performClick()
                ui.waitUntil(7000) { ui.onAllNodesWithText("没有移除记录").fetchSemanticsNodes().isNotEmpty() }
                releaseOld.countDown()
                check(oldReturned.await(4, TimeUnit.SECONDS))
                // Give the released I/O result a chance to enqueue a stale terminal query.
                val observedUnexpectedQuery = try {
                    ui.waitUntil(1000) { terminalCalls.get() != 0 }
                    true
                } catch (_: androidx.compose.ui.test.ComposeTimeoutException) { false }
                assertEquals(false, observedUnexpectedQuery)
                ui.onNodeWithText("没有移除记录").assertExists()
                ui.onNodeWithText("查看输出").assertDoesNotExist()
                assertEquals(3, reads.get())
            } finally {
                releaseOld.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }
    @Test fun leavingAndReturningToSameGatewayRetiresOldRecoveryLifetime() {
        for (holdManifest in listOf(false, true)) MockWebServer().use { server ->
            val localReads = AtomicInteger()
            val terminalPosts = AtomicInteger()
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            val released = CountDownLatch(1)
            val leftLocal = AtomicBoolean(false)
            fun hold() {
                held.countDown()
                release.await(12, TimeUnit.SECONDS)
                released.countDown()
            }
            val original = """{"workspaces":[{"id":"main","projectId":"p","path":"/orig","isMain":true}]}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody(
                        """{"machines":[{"id":"local","name":"本机"},{"id":"far","name":"远端"}]}""",
                    )
                    "/api/machines/local/projects" -> MockResponse().setBody("""[{"id":"p","name":"本机项目","path":"/repo"}]""")
                    "/api/machines/far/projects" -> MockResponse().setBody("""[]""")
                    "/api/machines/local/projects/p/workspaces" -> {
                        val visitRead = localReads.incrementAndGet()
                        if (!holdManifest && visitRead == 2) hold()
                        MockResponse().setBody(
                            if (leftLocal.get() && visitRead > 2)
                                """{"workspaces":[{"id":"main","projectId":"p","path":42,"isMain":true}]}"""
                            else original,
                        )
                    }
                    "/pi-web-plugins/manifest.json" -> {
                        if (holdManifest) hold()
                        MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"fixture-r"}]}""")
                    }
                    else -> {
                        if (request.method == "POST" && request.path?.endsWith("/terminal.list-runs") == true) terminalPosts.incrementAndGet()
                        MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            var selected by mutableStateOf(gateway)
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ProjectsScreen(gateway, selected, "服务", { id ->
                    if (id != "local") leftLocal.set(true)
                    selected = gateway.forMachine(id)
                }, {}, { _, _ -> }, {})
            } } } }
            fun visible(text: String) = ui.waitUntil(7000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            try {
                visible("移除记录")
                ui.onNodeWithText("移除记录").performClick()
                ui.waitUntil(7000) { held.count == 0L }
                ui.onNodeWithContentDescription("切换机器").performClick()
                ui.onNodeWithText("远端").performClick()
                visible("机器 · 远端")
                ui.onNodeWithContentDescription("切换机器").performClick()
                ui.onNodeWithText("本机").performClick()
                visible("机器 · 本机")
                visible("移除记录")
                ui.onNodeWithText("移除记录").performClick()
                visible("没有移除记录")
                release.countDown()
                check(released.await(4, TimeUnit.SECONDS))
                val stalePost = try {
                    ui.waitUntil(1000) { terminalPosts.get() != 0 }
                    true
                } catch (_: androidx.compose.ui.test.ComposeTimeoutException) { false }
                assertEquals(false, stalePost)
                ui.onNodeWithText("查看输出").assertDoesNotExist()
                ui.onNodeWithText("没有移除记录").assertExists()
            } finally {
                release.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }
}
