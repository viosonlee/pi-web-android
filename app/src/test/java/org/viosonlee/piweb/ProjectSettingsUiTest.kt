package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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

    private fun await(label: String) =
        ui.waitUntil(10000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
}
