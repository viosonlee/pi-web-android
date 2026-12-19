package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme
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
}
