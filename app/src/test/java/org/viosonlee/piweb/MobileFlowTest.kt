package org.viosonlee.piweb

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.*
import org.viosonlee.piweb.ui.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class MobileFlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val title = "移动端测试".repeat(12)
    private val project = Project("p", title, "/work")
    private val workspace = Workspace("w", "p", "/work", "main", true)
    private val session = SessionInfo("s", "/work", title, "", "", 0, "", false)

    private fun client(server: MockWebServer) =
        PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture")).forMachine("far")

    private fun render(content: @Composable () -> Unit) {
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { content() } } } }
    }

    private fun waitText(label: String) {
        ui.waitUntil(5000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertOneLine(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
    }

    @Test fun archiveRestoreAndConfirmOnlyOneDeletion() {
        MockWebServer().use { server ->
            val row = "第一行 " + "非常长的会话标题".repeat(8)
            val archived = AtomicReference<Boolean?>(false)
            val writes = LinkedBlockingQueue<Pair<String, JSONObject>>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = requireNotNull(request.requestUrl)
                    val path = url.encodedPath
                    return when {
                        request.method == "GET" && path == "/api/machines/far/sessions" -> {
                            val state = archived.get()
                            val body = if (state == null) "[]" else org.json.JSONArray().put(JSONObject()
                                .put("id", "s").put("cwd", "/work").put("persisted", true)
                                .put("name", row.replaceFirst(' ', '\n')).put("archived", state)).toString()
                            MockResponse().setBody(body)
                        }
                        request.method == "GET" && path.endsWith("/session-pins") ->
                            MockResponse().setBody("""{"ids":[],"revision":0}""")
                        request.method == "GET" && path.endsWith("/sessions/unread") ->
                            MockResponse().setBody("""{"catalogId":"test","catalogRevision":0,"sessions":[]}""")
                        request.method == "POST" && path.endsWith("/bulk/archive") -> {
                            writes.add("archive" to JSONObject(request.body.readUtf8()))
                            archived.set(true)
                            MockResponse().setBody("""{"archived":true,"archivedSessionIds":["s"],"failures":[],"generatedAt":"now"}""")
                        }
                        request.method == "POST" && path.endsWith("/s/restore") -> {
                            writes.add("restore" to JSONObject(request.body.readUtf8()))
                            archived.set(false)
                            MockResponse().setBody("""{"restored":true}""")
                        }
                        request.method == "POST" && path.endsWith("/bulk/delete-archived") -> {
                            writes.add("delete" to JSONObject(request.body.readUtf8()))
                            archived.set(null)
                            MockResponse().setBody("""{"deleted":true,"deletedSessionIds":["s"],"failures":[],"generatedAt":"now"}""")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = client(server)
            render { SessionsScreen(gateway, project, workspace, {}, {}, {}, {}, {}) }
            // Initial list rows can appear before the parallel pin/unread reads finish.
            val enabledRow = hasText(row) and hasClickAction() and isEnabled()
            ui.waitUntil(5000) { ui.onAllNodes(enabledRow).fetchSemanticsNodes().size == 1 }
            assertOneLine(title)
            assertOneLine(row)
            ui.onNode(enabledRow).performTouchInput { longClick() }
            waitText("归档会话")
            ui.onNodeWithText("归档会话").performClick()
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithText("已归档").performClick()
            ui.onNodeWithContentDescription("会话操作").performClick()
            ui.onNodeWithText("恢复会话").performClick()
            waitText("暂无已归档会话")
            ui.onNodeWithText("会话").performClick()
            ui.onNodeWithText("批量选择").performClick()
            ui.onNodeWithText("全选").performClick()
            ui.onNodeWithText("归档（1）").performClick()
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithText("已归档").performClick()
            ui.onNodeWithContentDescription("会话操作").performClick()
            ui.onNodeWithText("永久删除").performClick()
            ui.onNodeWithText("取消").performClick()
            assertEquals(listOf("archive", "restore", "archive"), writes.map { it.first })
            assertEquals(true, archived.get())
            ui.onNodeWithContentDescription("会话操作").performClick()
            ui.onNodeWithText("永久删除").performClick()
            ui.onNodeWithText("确认删除").performClick()
            waitText("暂无已归档会话")
            assertEquals(listOf("archive", "restore", "archive", "delete"), writes.map { it.first })
            val refs = writes.last().second.getJSONArray("sessions")
            assertEquals(1, refs.length())
            assertEquals("s", refs.getJSONObject(0).getString("id"))
            assertEquals("/work", refs.getJSONObject(0).getString("cwd"))
        }
    }

    @Test fun renamePreservesUserInputOnFailureAndUpdatesOnlyAfterAcknowledgement() {
        MockWebServer().use { server ->
            val names = LinkedBlockingQueue<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                    "/api/machines/far/sessions" ->
                        MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"旧名称","persisted":true}]""")
                    "/api/machines/far/navigation/projects/p/workspaces/w/session-pins" ->
                        MockResponse().setBody("""{"ids":[],"revision":0}""")
                    "/api/machines/far/sessions/unread" ->
                        MockResponse().setBody("""{"catalogId":"test","catalogRevision":0,"sessions":[]}""")
                    "/api/machines/far/sessions/s/name" -> {
                        val body = JSONObject(request.body.readUtf8())
                        if (request.method != "POST" || body.optString("cwd") != "/work") {
                            MockResponse().setResponseCode(400)
                        } else {
                            names.add(body.getString("name"))
                            MockResponse().setBody(JSONObject().put("accepted", names.size > 1).toString())
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = client(server)
            render { SessionsScreen(gateway, project, workspace, {}, {}, {}, {}, {}) }
            waitText("旧名称")
            val enabledMenu = hasContentDescription("会话操作") and hasClickAction() and isEnabled()
            ui.waitUntil(5000) { ui.onAllNodes(enabledMenu).fetchSemanticsNodes().size == 1 }
            ui.onNode(enabledMenu).performClick()
            waitText("重命名")
            ui.onNodeWithText("重命名").performClick()
            ui.onNode(hasSetTextAction()).performTextReplacement(" 新名称 ")
            ui.onNodeWithText("保存").performClick()
            waitText("服务器未确认会话改名")
            ui.onNodeWithText("旧名称").assertExists()
            ui.onNodeWithText(" 新名称 ").assertExists()
            assertEquals(listOf("新名称"), names.toList())
            val retrySave = hasText("保存") and hasClickAction() and isEnabled()
            ui.waitUntil(5000) { ui.onAllNodes(retrySave).fetchSemanticsNodes().size == 1 }
            ui.onNode(retrySave).performClick()
            // The lasting success evidence is the renamed row and the second request, not a transient toast.
            ui.waitUntil(5000) {
                names.size == 2 &&
                    ui.onAllNodesWithText("旧名称").fetchSemanticsNodes().isEmpty() &&
                    ui.onAllNodesWithText("新名称").fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("新名称").assertExists()
            ui.onNodeWithText("旧名称").assertDoesNotExist()
            assertEquals(listOf("新名称", "新名称"), names.toList())
        }
    }

    private fun socket(onOpen: (WebSocket) -> Unit = {}) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    })

    @Test fun visibleCloseActionTargetsTheNewTerminalAndReturnsToPrevious() {
        MockWebServer().use { server ->
            val closed = LinkedBlockingQueue<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.pathSegments.last()) {
                    "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"r"}]}""")
                    "terminal.list" -> MockResponse().setBody("""[{"id":"old","name":"已有终端"}]""")
                    "terminal.create" -> MockResponse().setBody("""{"id":"new","name":"$title"}""")
                    "terminal.attach" -> socket()
                    "terminal.close" -> {
                        closed.add(JSONObject(request.body.readUtf8()).getJSONObject("input").getString("terminalId"))
                        MockResponse().setBody("""{"closed":true}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val gateway = client(server)
            render { TerminalScreen(gateway, "p", "w", "/work") {} }
            waitText("已有终端")
            ui.onNodeWithContentDescription("新建终端").performClick()
            waitText(title)
            ui.onNodeWithText("关闭终端").assertIsDisplayed().performClick()
            ui.onNodeWithText("取消").performClick()
            assertTrue(closed.isEmpty())
            ui.onNodeWithText("关闭终端").performClick()
            ui.onNodeWithText("确认关闭").performClick()
            waitText("已有终端")
            assertEquals("new", closed.poll(1, TimeUnit.SECONDS))
            render { }
            ui.waitForIdle()
        }
    }

    @Test fun notificationTapOpensRemoteChatInRunningActivity() {
        MockWebServer().use { server ->
            val paths = LinkedBlockingQueue<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.pathSegments.last()) {
                    "events" -> socket()
                    "transcript-snapshot" -> {
                        paths.add(request.path!!)
                        MockResponse().setBody("""{"page":{"messages":[{"role":"assistant","content":"任务结果"}]},"seq":12}""")
                    }
                    "notifications" -> MockResponse().setBody("""{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":0},"dismissThrough":{"order":0,"overflowWatermark":0},"notifications":[]}""")
                    else -> MockResponse().setBody("[]")
                }
            }
            val target = CompletionTarget(server.url("/").toString().trimEnd('/'), "far", "p", "w", "/work", "s")
            ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE).edit()
                .putString("baseUrl", target.server).putString("cookie", "pi_auth=fixture").commit()
            ui.activityRule.scenario.recreate()
            waitText("项目")
            val pending = ui.activity.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            pending.edit().putString("open:task", target.encode()).commit()
            val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", "task")
            ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
            waitText("任务结果")
            assertTrue(paths.poll(1, TimeUnit.SECONDS)!!.startsWith("/api/machines/far/sessions/s/transcript-snapshot?cwd=%2Fwork"))
            assertFalse(pending.contains("open:task"))
            ui.onNode(hasSetTextAction()).performTextInput("未发出的草稿")
            pending.edit().putString("open:next", target.copy(session = "another").encode()).commit()
            intent.putExtra("pi-web-completion", "next")
            ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
            waitText("留在此页")
            ui.onNodeWithText("留在此页").performClick()
            ui.onNodeWithText("未发出的草稿").assertExists()
            ui.onNodeWithContentDescription("返回").performClick()
            waitText("已归档")
            ui.waitForIdle()
        }
    }

    @Test fun pluginTrayAndComposerAtPhoneWidth() {
        MockWebServer().use { server ->
            val sockets = LinkedBlockingQueue<WebSocket>()
            val cleared = LinkedBlockingQueue<JSONObject>()
            fun inbox(rev: Int, count: Int) = """{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":$rev,"retainedCount":$count},"dismissThrough":{"order":$count,"overflowWatermark":0},"notifications":[]}"""
            val snapshot = AtomicReference(inbox(0, 0))
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.pathSegments.last()) {
                    "events" -> socket { sockets.add(it) }
                    "transcript-snapshot" -> MockResponse().setBody("""{"page":{"messages":[{"role":"user","content":"开始"}]},"seq":90}""")
                    "notifications" -> MockResponse().setBody(snapshot.get())
                    "dismiss-all" -> {
                        snapshot.set(inbox(2, 0))
                        cleared.add(JSONObject(request.body.readUtf8()))
                        MockResponse().setBody(inbox(2, 0))
                    }
                    "commands" -> MockResponse().setBody("[]")
                    else -> MockResponse().setBody("{}")
                }
            }
            val gateway = client(server)
            render { ChatScreen(gateway, session, {}) }
            waitText("开始")
            assertOneLine(title)
            val ws = checkNotNull(sockets.poll(2, TimeUnit.SECONDS))
            val event = JSONObject(inbox(1, 1)).put("type", "notifications.inbox").put("seq", 89)
                .put("delta", JSONObject("""{"kind":"added","notification":{"message":"pi-vcc 设置已更新","severity":"info","id":"n","order":1}}"""))
            val live = JSONObject(inbox(1, 1))
            live.getJSONArray("notifications").put(event.getJSONObject("delta").getJSONObject("notification"))
            snapshot.set(live.toString())
            ws.send(event.toString())
            waitText("pi-vcc 设置已更新")
            ui.onNodeWithContentDescription("折叠通知").performClick()
            ui.onNodeWithText("pi-vcc 设置已更新").assertDoesNotExist()
            ui.onNodeWithContentDescription("展开通知").performClick()
            ui.onNodeWithText("pi-vcc 设置已更新").assertIsDisplayed()
            ui.onNodeWithText("清空").performClick()
            assertEquals(1, cleared.poll(3, TimeUnit.SECONDS)?.getInt("throughOrder"))
            ui.onNode(hasSetTextAction()).performTextInput("第一行\n第二行\n第三行\n第四行\n第五行")
            ui.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
            ui.onNodeWithContentDescription("添加附件").assertIsDisplayed()
            ws.send("""{"type":"command.output","seq":91,"level":"info","message":"命令输出"}""")
            waitText("命令输出")
            render { }
            ui.waitForIdle()
        }
    }
}
