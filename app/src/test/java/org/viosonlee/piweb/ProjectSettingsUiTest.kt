package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.ui.ProjectSettingsDialog
import org.viosonlee.piweb.ui.PiWebTheme
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectSettingsUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @org.junit.After fun closeUi() {
        ui.runOnUiThread { ui.activity.setContent {} }
        ui.waitForIdle()
    }

    @Test fun projectCardClearsOverrideAndNewWorktreeUsesResolvedInheritedDirectory() {
        MockWebServer().use { server ->
            val inherited = AtomicBoolean(false)
            val patch = AtomicReference<JSONObject>()
            val creation = AtomicReference<JSONObject>()
            val project = """{"id":"p","name":"样本项目","path":"/repo"}"""
            fun reply(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> reply("""{"machines":[{"id":"pi","name":"远端"}]}""")
                    "/api/machines/pi/projects" -> reply("[$project]")
                    "/api/machines/pi/projects/p/workspaces" -> reply("""{"workspaces":[{"id":"main","projectId":"p","path":"/repo","isMain":true}]}""")
                    "/api/machines/pi/projects/p/settings" -> if (inherited.get()) {
                        reply("""{"project":$project,"worktreeFolder":{"path":"/machine/p","source":"machine"}}""")
                    } else {
                        reply("""{"project":{"id":"p","name":"样本项目","path":"/repo","worktreeFolder":"trees"},"worktreeFolder":{"path":"/repo/trees","source":"project"}}""")
                    }
                    "/api/machines/pi/projects/p" -> {
                        check(request.method == "PATCH")
                        patch.set(JSONObject(request.body.readUtf8()))
                        inherited.set(true)
                        reply(project)
                    }
                    "/api/machines/pi/pi-web-plugins/manifest.json" -> reply("""{"plugins":[{"id":"workflows","pairedRequestVersion":1,"backendRevision":"fixture-r"}]}""")
                    "/api/machines/pi/paired-plugin-backends/workflows/projects/p/prepare" -> reply("""{"workspacePath":"/repo","manual":{"startingRefs":["main"]}}""")
                    "/api/machines/pi/paired-plugin-backends/workflows/projects/p/create-worktree" -> {
                        val input = JSONObject(request.body.readUtf8()).getJSONObject("input")
                        creation.set(input)
                        reply(JSONObject().put("path", input.getString("destination")).toString())
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            val client = gateway.forMachine("pi")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    ProjectsScreen(gateway, client, "服务", {}, {}, { _, _ -> }, {})
                } } }
            }
            await("项目设置")
            ui.onNodeWithText("项目设置").performClick()
            await("当前生效目录 · 项目设置")
            ui.onNodeWithText("保存设置").assertIsNotEnabled()
            ui.onNode(hasText("工作树默认目录") and hasSetTextAction()).performTextClearance()
            ui.onNodeWithText("保存设置").assertIsEnabled().performClick()
            ui.waitUntil(7000) {
                inherited.get() && ui.onAllNodesWithText("当前生效目录 · 项目设置").fetchSemanticsNodes().isEmpty()
            }
            await("新建 Git 工作树")
            ui.onNodeWithText("新建 Git 工作树").performClick()
            await("默认目录：/machine/p")
            ui.onNode(hasText("工作树名称") and hasSetTextAction()).performTextReplacement("新 功能")
            ui.onNodeWithText("/machine/p/新 功能").assertExists()
            ui.onNodeWithText("确认创建").assertIsEnabled().performClick()
            await("工作树已创建：/machine/p/新 功能\n关闭后可在项目的工作区列表中查看。")
            assertEquals("/worktreeFolder", patch.get().getJSONArray("unset").getString(0))
            assertFalse(patch.get().has("set"))
            assertEquals("/machine/p/新 功能", creation.get().getString("destination"))
            assertEquals("新-功能", creation.get().getString("branch"))
        }
    }

    @Test fun settingsRetryAndEnvironmentLockStillPermitRenaming() {
        MockWebServer().use { server ->
            val attempts = java.util.concurrent.atomic.AtomicInteger()
            val saved = AtomicReference<JSONObject>()
            val project = """{"id":"p","name":"项目甲","path":"/repo","worktreeFolder":"ignored"}"""
            fun reply(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines/local/projects/p/settings" -> if (attempts.incrementAndGet() == 1) {
                        reply("""{"error":"unavailable"}""").setResponseCode(422)
                    } else {
                        reply("""{"project":$project,"worktreeFolder":{"path":"/env/p","source":"environment","enforcedBy":"PI_WEB_WORKTREE_FOLDER"}}""")
                    }
                    "/api/machines/local/projects/p" -> {
                        saved.set(JSONObject(request.body.readUtf8()))
                        reply("""{"id":"p","name":"新名称","path":"/repo","worktreeFolder":"ignored"}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    ProjectSettingsDialog(client, Project("p", "项目甲", "/repo"), {}, {})
                } } }
            }
            try {
                await("重试读取")
            } catch (e: Throwable) {
                throw AssertionError("Settings requests=${attempts.get()}, HTTP error shown=" +
                    ui.onAllNodesWithText("HTTP 422", substring = true).fetchSemanticsNodes().isNotEmpty() +
                    ", title shown=" + ui.onAllNodesWithText("项目设置").fetchSemanticsNodes().isNotEmpty(), e)
            }
            ui.onNodeWithText("保存设置").assertDoesNotExist()
            ui.onNodeWithText("重试读取").performClick()
            await("当前生效目录 · 环境变量锁定")
            ui.onNodeWithText("工作树默认目录").assertIsNotEnabled()
            ui.onNode(hasText("项目名称") and hasSetTextAction()).performTextReplacement("新名称")
            ui.onNodeWithText("保存设置").assertIsEnabled().performClick()
            ui.waitUntil(7000) { saved.get() != null }
            assertEquals(2, attempts.get())
            assertEquals("新名称", saved.get().getJSONObject("set").getString("name"))
            assertEquals(1, saved.get().getJSONObject("set").length())
            assertFalse(saved.get().has("unset"))
        }
    }

    @Test fun directoryChoiceAndOpenRequeryOnlyTheSelectedProject() {
        MockWebServer().use { server ->
            val created = java.util.concurrent.atomic.AtomicInteger()
            val listed = AtomicBoolean()
            val opened = AtomicReference<String>()
            val project = """{"id":"p","name":"样本项目","path":"/repo"}"""
            fun reply(body: String) = MockResponse().setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path!!.substringBefore('?')) {
                    "/api/machines" -> reply("""{"machines":[{"id":"pi","name":"远端"}]}""")
                    "/api/machines/pi/projects" -> reply("[$project]")
                    "/api/machines/pi/projects/p/workspaces" -> {
                        val extra = if (listed.get()) """,{"id":"server-id","projectId":"p","path":"/resolved","isMain":false}""" else ""
                        reply("""{"workspaces":[{"id":"main","projectId":"p","path":"/resolved","isMain":true},{"id":"malformed","projectId":"p","path":"/resolved"},{"id":"wrong","projectId":"p","path":"/chosen/X","isMain":false}$extra]}""")
                    }
                    "/api/machines/pi/project-directories" -> {
                        if (request.requestUrl!!.queryParameter("q") == "/trees/") reply("""[{"path":"/chosen"}]""")
                        else reply("[]")
                    }
                    "/api/machines/pi/projects/p/settings" -> reply("""{"project":$project,"worktreeFolder":{"path":"/trees","source":"suggested"}}""")
                    "/api/machines/pi/pi-web-plugins/manifest.json" -> reply("""{"plugins":[{"id":"workflows","pairedRequestVersion":1,"backendRevision":"r"}]}""")
                    "/api/machines/pi/paired-plugin-backends/workflows/projects/p/prepare" -> reply("""{"workspacePath":"/repo","manual":{"startingRefs":[]}}""")
                    "/api/machines/pi/paired-plugin-backends/workflows/projects/p/create-worktree" -> {
                        created.incrementAndGet()
                        check(JSONObject(request.body.readUtf8()).getJSONObject("input").getString("destination") == "/chosen/X")
                        reply("""{"path":"/resolved","warning":"检查日志"}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            val client = gateway.forMachine("pi")
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    ProjectsScreen(gateway, client, "服务", {}, {}, { _, w -> opened.set(w.id) }, {})
                } } }
            }
            await("新建 Git 工作树")
            ui.onNodeWithText("新建 Git 工作树").performClick()
            await("默认目录：/trees")
            ui.onNode(hasText("工作树名称") and hasSetTextAction()).performTextReplacement("X")
            ui.onNodeWithText("浏览服务器目录").performClick()
            await("/chosen")
            ui.onNodeWithText("/chosen").performClick()
            ui.onNodeWithText("使用此目录").performClick()
            ui.onNode(hasText("/chosen/X") and hasSetTextAction()).assertExists()
            val branchInput = ui.onNode(hasText("新分支名") and hasSetTextAction())
            branchInput.performTextReplacement("HEAD")
            ui.onNodeWithText("确认创建").assertIsEnabled().performClick()
            await("请输入有效的新分支名")
            assertEquals(0, created.get())
            ui.onNode(hasText("/chosen/X") and hasSetTextAction()).assertExists()
            branchInput.performTextReplacement("X")
            ui.onNodeWithText("确认创建").performClick()
            await("打开工作区")
            ui.onNodeWithText("打开工作区").performClick()
            await("尚未在此项目找到唯一匹配的工作区，请稍后重试打开。")
            assertEquals(null, opened.get())
            listed.set(true)
            ui.onNodeWithText("打开工作区").performClick()
            ui.waitUntil(5000) { opened.get() != null }
            assertEquals("server-id", opened.get())
            assertEquals(1, created.get())
        }
    }

    @Test fun remoteTrustFailureDoesNotChangeValueAndRemovalOutputUsesExecutionWorkspace() {
        MockWebServer().use { server ->
            val changes = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
            val trustRequests = java.util.concurrent.CopyOnWriteArrayList<String>()
            val requests = java.util.concurrent.LinkedBlockingQueue<String>()
            val run = """{"id":"r","createdAt":"2026-04-03","projectId":"p","workspaceId":"main","terminalId":"t","status":"failed","origin":"core","metadata":{"pi.operation":"workspace.delete","target.workspaceId":"child","target.workspacePath":"/tree"}}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!
                    fun reply(body: String) = MockResponse().setBody(body)
                    return when {
                        path == "/api/machines" -> reply("""{"machines":[{"id":"pi","name":"远端"}]}""")
                        !path.startsWith("/api/machines/pi/") -> MockResponse().setResponseCode(404)
                        path.endsWith("/projects") -> reply("""[{"id":"p","name":"项目","path":"/repo"}]""")
                        path.endsWith("/p/workspaces") -> reply("""{"workspaces":[{"id":"main","projectId":"p","path":"/repo","isMain":true},{"id":"child","projectId":"p","path":"/tree","isMain":false}]}""")
                        path.endsWith("/trust") -> {
                            trustRequests.add(path)
                            if (!path.endsWith("/p/workspaces/child/trust")) return MockResponse().setResponseCode(404)
                            if (request.method == "PUT") {
                                changes.add(JSONObject(request.body.readUtf8()).getBoolean("trusted"))
                                if (changes.size == 1) return MockResponse().setResponseCode(403)
                            }
                            val value = changes.size == 2
                            reply("""{"path":"/tree","trusted":$value,"decision":$value}""")
                        }
                        path.endsWith("manifest.json") -> reply("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"r"}]}""")
                        path.endsWith("/main/terminal.list-runs") -> reply("[$run]")
                        path.endsWith("/child/terminal.list-runs") -> reply("[]")
                        path.endsWith("/main/terminal.list") -> {
                            requests.add(path)
                            reply("""[{"id":"wrong","name":"第一个"},{"id":"t","name":"移除任务"}]""")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = PiWebClient(ServerProfile("test", server.url("/").toString(), ""))
            val client = gateway.forMachine("pi")
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ProjectsScreen(gateway, client, "服务", {}, {}, { _, _ -> }, {})
            } } } }
            await("查看输出")
            ui.onNodeWithContentDescription("管理工作区信任：/tree").performClick()
            await("工作区信任")
            try {
                await("未信任")
                awaitEnabled("信任工作区")
            } catch (e: Throwable) {
                val loadError = ui.onAllNodesWithText("无法确认信任状态，请重新读取").fetchSemanticsNodes().isNotEmpty()
                throw AssertionError("Expected read-only untrusted state; requests: $trustRequests; load error: $loadError", e)
            }
            assertEquals(listOf("/api/machines/pi/projects/p/workspaces/child/trust"), trustRequests)
            ui.onNodeWithText("信任工作区").performClick()
            await("重新读取")
            ui.onNodeWithText("未信任").assertExists()
            ui.onNodeWithText("重新读取").performClick()
            awaitEnabled("信任工作区")
            ui.onNodeWithText("信任工作区").performClick()
            await("撤销信任")
            ui.onNodeWithText("撤销信任").performClick()
            await("未信任")
            assertEquals(listOf(true,true,false), changes)
            ui.onNodeWithText("关闭").performClick()
            ui.onNodeWithText("查看输出").performClick()
            await("移除任务")
            assertEquals(1, requests.size)
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    private fun awaitEnabled(label: String) =
        ui.waitUntil(10000) { ui.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }

    private fun await(label: String) =
        ui.waitUntil(10000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
}
