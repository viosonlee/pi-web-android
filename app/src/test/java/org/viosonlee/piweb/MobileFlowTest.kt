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

    private fun waitDescription(label: String) {
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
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
            waitText("恢复会话")
            ui.onNodeWithText("恢复会话").performClick()
            waitText("暂无已归档会话")
            ui.onNodeWithText("会话").performClick()
            ui.onNodeWithText("批量选择").performClick()
            ui.onNodeWithText("全选").performClick()
            ui.onNodeWithText("归档（1）").performClick()
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithText("已归档").performClick()
            waitText(row)
            waitDescription("会话操作")
            ui.onNodeWithContentDescription("会话操作").performClick()
            waitText("永久删除")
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
            val startup = ChatStartupTestTrace()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    startup.request(request)
                    return when (request.requestUrl!!.pathSegments.last()) {
                        "projects" -> MockResponse().setBody("""[{"id":"p","name":"通知项目","path":"/work"}]""")
                        "workspaces" -> MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true}]}""")
                        "sessions" -> MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"已打开任务","archived":false}]""")
                        "events" -> socket { startup.mark("fixture WebSocket opened") }
                        "transcript-snapshot" -> {
                            paths.add(request.path!!)
                            startup.mark("fixture supplied transcript snapshot")
                            MockResponse().setBody("""{"page":{"messages":[{"role":"assistant","content":"任务结果"}]},"seq":12}""")
                        }
                        "notifications" -> MockResponse().setBody("""{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":0},"dismissThrough":{"order":0,"overflowWatermark":0},"notifications":[]}""")
                        else -> MockResponse().setBody("[]")
                    }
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
            startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitText("任务结果") }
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

    @Test fun notificationTapOpensNewlyArchivedSessionReadOnlyWithCurrentProject() {
        MockWebServer().use { server ->
            val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = checkNotNull(request.requestUrl).encodedPath
                    paths.add(path)
                    return when (path) {
                        "/api/machines/far/projects" ->
                            MockResponse().setBody("""[{"id":"p","name":"通知归档项目","path":"/work"}]""")
                        "/api/machines/far/projects/p/workspaces" ->
                            MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","label":"真实工作区","isMain":true,"effectiveConfig":{"uploads":{"defaultFolder":""}}}]}""")
                        "/api/machines/far/sessions" ->
                            MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"归档任务会话","archived":true}]""")
                        "/api/machines/far/sessions/s/messages" ->
                            MockResponse().setBody("""{"start":0,"total":1,"messages":[{"role":"user","content":"旧任务只读消息"}]}""")
                        else -> MockResponse().setBody("[]")
                    }
                }
            }
            val target = CompletionTarget(server.url("/").toString().trimEnd('/'), "far", "p", "w", "/work", "s")
            ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE).edit()
                .putString("baseUrl", target.server).putString("cookie", "pi_auth=fixture").commit()
            ui.activityRule.scenario.recreate()
            waitText("项目")
            val pending = ui.activity.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            pending.edit().putString("open:archived", target.encode()).commit()
            val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", "archived")
            ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
            waitText("旧任务只读消息")
            ui.onNodeWithText("归档任务会话").assertExists()
            ui.onNodeWithContentDescription("发送").assertDoesNotExist()
            assertFalse(paths.any { it.endsWith("/events") || it.endsWith("/transcript-snapshot") })
            ui.onNodeWithContentDescription("返回").performClick()
            waitText("通知归档项目")
            render {}
        }
    }

    @Test fun repeatedNotificationRevalidatesCurrentChatAndKeepsDraftAcrossArchiveStateChanges() {
        MockWebServer().use { server ->
            val archived = AtomicReference(false)
            val snapshotText = AtomicReference("原实时任务消息")
            val lookups = LinkedBlockingQueue<String>()
            val sockets = java.util.concurrent.atomic.AtomicInteger()
            val socketClosures = LinkedBlockingQueue<Int>()
            val writes = LinkedBlockingQueue<String>()
            val startup = ChatStartupTestTrace()
            val machinePath = "/api/machines/far"
            val sessionPath = "$machinePath/sessions/s"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    startup.request(request)
                    val url = checkNotNull(request.requestUrl)
                    if (request.method != "GET") {
                        writes.add(checkNotNull(request.path))
                        return MockResponse().setResponseCode(405)
                    }
                    return when (url.encodedPath) {
                        "$machinePath/projects" -> {
                            lookups.add(checkNotNull(request.path))
                            MockResponse().setBody("""[{"id":"p","name":"通知项目","path":"/work"}]""")
                        }
                        "$machinePath/projects/p/workspaces" -> {
                            lookups.add(checkNotNull(request.path))
                            MockResponse().setBody("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true}]}""")
                        }
                        "$machinePath/sessions" -> {
                            lookups.add(checkNotNull(request.path))
                            MockResponse().setBody("""[{"id":"s","cwd":"/work","name":"同一个任务","archived":${archived.get()}}]""")
                        }
                        "$sessionPath/events" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                startup.mark("fixture WebSocket opened")
                                sockets.incrementAndGet()
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                socketClosures.add(code)
                                webSocket.close(1000, null)
                            }
                        })
                        "$sessionPath/transcript-snapshot" -> {
                            startup.mark("fixture supplied transcript snapshot")
                            val text = snapshotText.get()
                            MockResponse().setBody("""{"page":{"messages":[{"role":"assistant","content":"$text"}]},"seq":12}""")
                        }
                        "$sessionPath/messages" -> {
                            if (url.queryParameter("cwd") != "/work" || url.queryParameter("before") != null)
                                return MockResponse().setResponseCode(400)
                            MockResponse().setBody("""{"start":0,"total":1,"messages":[{"role":"assistant","content":"当前任务是只读的"}]}""")
                        }
                        "$sessionPath/notifications" -> MockResponse().setBody("""{"daemonInstanceId":"d","summary":{"sessionId":"s","cwd":"/work","inboxRevision":0},"dismissThrough":{"order":0,"overflowWatermark":0},"notifications":[]}""")
                        else -> MockResponse().setBody("[]")
                    }
                }
            }

            fun assertScopedLookup() {
                for (path in listOf("$machinePath/projects", "$machinePath/projects/p/workspaces",
                    "$machinePath/sessions?cwd=%2Fwork")) {
                    ui.waitUntil(5000) { lookups.peek() != null }
                    assertEquals(path, lookups.poll())
                }
            }

            val target = CompletionTarget(server.url("/").toString().trimEnd('/'), "far", "p", "w", "/work", "s")
            try {
                ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE).edit()
                    .clear().putString("baseUrl", target.server).putString("cookie", "pi_auth=fixture").commit()
                ui.activityRule.scenario.recreate()
                waitText("项目")

                fun tap(token: String) {
                    val pending = ui.activity.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
                    assertTrue(pending.edit().putString("open:$token", target.encode()).commit())
                    val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", token)
                    ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
                    assertFalse(pending.contains("open:$token"))
                }

                val draft = "此草稿尚未发送"
                tap("same-chat-live")
                startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitText("原实时任务消息") }
                assertScopedLookup()
                ui.onNode(hasSetTextAction()).performTextInput(draft)
                ui.onNode(hasSetTextAction() and hasText(draft)).assertExists()
                ui.waitUntil(5000) { sockets.get() == 1 }

                archived.set(true)
                tap("same-chat-archived")
                startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitText("当前任务是只读的") }
                assertScopedLookup()
                ui.onNodeWithText("已归档 · 只读").assertExists()
                ui.onNode(hasSetTextAction()).assertDoesNotExist()
                ui.onNodeWithContentDescription("发送").assertDoesNotExist()
                assertEquals(1000, socketClosures.poll(3, TimeUnit.SECONDS))
                assertEquals(1, sockets.get())

                archived.set(false)
                snapshotText.set("恢复后的任务消息")
                tap("same-chat-unarchived")
                startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitText("恢复后的任务消息") }
                assertScopedLookup()
                ui.onNodeWithText("已归档 · 只读").assertDoesNotExist()
                ui.onNode(hasSetTextAction() and hasText(draft)).assertExists()
                ui.waitUntil(5000) { sockets.get() == 2 }
                assertTrue(writes.isEmpty())
            } finally {
                render {}
            }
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
    @Test fun workspaceTaskEntryRequiresConfirmationAndOpensOnlyItsTerminal() {
        MockWebServer().use { server ->
            val inputs = LinkedBlockingQueue<JSONObject>()
            val task = """{"version":1,"tasks":[{"id":"build","command":"echo fixture","title":"构建样例","confirm":true}]}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    if (!path.startsWith("/api/machines/far/")) return MockResponse().setResponseCode(404)
                    return when (path.substringAfterLast('/')) {
                        "sessions", "terminal.list-runs" -> MockResponse().setBody("[]")
                        "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"workspace-tasks"},{"id":"pi-web.terminal","backendRevision":"r"}]}""")
                        "file" -> {
                            check(request.requestUrl!!.queryParameter("path") == ".pi-web/tasks.json")
                            MockResponse().setBody(JSONObject().put("content",task).toString())
                        }
                        "terminal.run" -> {
                            check(path.endsWith("/projects/p/workspaces/w/terminal.run"))
                            inputs.add(JSONObject(request.body.readUtf8()).getJSONObject("input"))
                            MockResponse().setBody("""{"projectId":"p","workspaceId":"w","terminalId":"job","title":"构建样例","status":"running","id":"r","metadata":{"pi.plugin":"workspace-tasks","task.id":"build"}}""")
                        }
                        "terminal.list" -> MockResponse().setBody("""[{"id":"other","name":"无关终端"},{"id":"job","name":"构建终端"}]""")
                        "terminal.attach" -> socket()
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = client(server)
            render { SessionsScreen(gateway, project, workspace, {}, {}, {}, {}, {}) }
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithContentDescription("工作区选项").performClick()
            ui.onNodeWithText("工作区任务").performClick()
            ui.waitUntil(8000) { ui.onAllNodes(hasText("运行任务") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("运行任务").performClick()
            ui.onNodeWithText("取消").performClick()
            assertTrue(inputs.isEmpty())
            ui.onNodeWithText("运行任务").performClick()
            ui.onNodeWithText("确认运行").performClick()
            waitText("构建终端")
            val body = inputs.remove()
            assertEquals("echo fixture",body.getString("command"))
            assertEquals("build",body.getJSONObject("metadata").getString("task.id"))
            assertTrue(inputs.isEmpty())
            render {}
        }
    }

    @Test fun scheduleEntryLoadsMachineHistoryAndPrompt() {
        MockWebServer().use { server ->
            val task = """{"id":"job","name":"每月检查","schedule":{"kind":"cron","expression":"0 8 1 * *"},"timezone":"Asia/Tokyo","projectId":"p","workspaceId":"w","paused":false,"archived":false}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    if (path.endsWith("/sessions")) return MockResponse().setBody("[]")
                    if (path.endsWith("/manifest.json")) return MockResponse().setBody("""{"plugins":[{"id":"scheduled-tasks","pairedRequestVersion":1,"backendRevision":"r"}]}""")
                    if (!path.startsWith("/api/machines/far/paired-plugin-backends/scheduled-tasks/")) return MockResponse().setResponseCode(404)
                    val body = JSONObject(request.body.readUtf8())
                    check(body.getString("scope") == "machine")
                    return when (path.substringAfterLast('/')) {
                        "overview" -> MockResponse().setBody("""{"tasks":[$task]}""")
                        "history" -> {
                            check(body.getJSONObject("input").getString("taskId") == "job")
                            MockResponse().setBody("""{"executions":[{"id":"e","task":$task,"trigger":"scheduled","createdAt":"2026-09-01T00:00:00Z","status":"completed","latestReport":{"summary":"无异常"}}],"nextOffset":null}""")
                        }
                        "execution" -> MockResponse().setBody("""{"task":{"prompt":"检查样本数据"}}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = client(server)
            render { SessionsScreen(gateway, project, workspace, {}, {}, {}, {}, {}) }
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithContentDescription("工作区选项").performClick()
            ui.onNodeWithText("定时任务").performClick()
            waitText("每月检查")
            ui.onNodeWithText("任务历史").performClick()
            ui.waitUntil(8000) { ui.onAllNodesWithText("无异常",substring=true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("无异常",substring=true).assertExists()
            ui.onNodeWithText("查看提示词").performClick()
            waitText("检查样本数据")
            render {}
        }
    }

    @Test fun scheduledRunOpensOnlyItsServerConfirmedSessionInTheSelectedMachine() {
        MockWebServer().use { server ->
            val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
            val lookups = java.util.concurrent.atomic.AtomicInteger()
            val target = AtomicReference<ResolvedScheduledConversation>()
            val sourceTask = """{"id":"job","name":"周期检查","schedule":{"kind":"cron","expression":"0 8 1 * *"},"timezone":"Asia/Tokyo","projectId":"p","workspaceId":"w","paused":false,"archived":false}"""
            val historicalTask = sourceTask.replace("\"projectId\":\"p\"", "\"projectId\":\"other-p\"")
                .replace("\"workspaceId\":\"w\"", "\"workspaceId\":\"other-w\"")
            fun reply(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    paths.add(path)
                    return when (path) {
                        "/api/machines/far/sessions" -> when (request.requestUrl!!.queryParameter("cwd")) {
                            "/work" -> reply("[]")
                            "/other" -> {
                                val cwd = if (lookups.incrementAndGet() == 1) "/work" else "/other"
                                reply("""[{"id":"session-target","cwd":"$cwd","name":"计划会话","archived":true}]""")
                            }
                            else -> reply("{}").setResponseCode(404)
                        }
                        "/api/machines/far/pi-web-plugins/manifest.json" ->
                            reply("""{"plugins":[{"id":"scheduled-tasks","pairedRequestVersion":1,"backendRevision":"r"}]}""")
                        "/api/machines/far/paired-plugin-backends/scheduled-tasks/overview" -> reply("""{"tasks":[$sourceTask]}""")
                        "/api/machines/far/paired-plugin-backends/scheduled-tasks/history" -> reply(
                            """{"executions":[{"id":"e","task":$historicalTask,"sessionId":"session-target","status":"completed","trigger":"scheduled","createdAt":"2026-09-01T00:00:00Z"}],"nextOffset":null}""",
                        )
                        "/api/machines/far/projects" -> reply("""[{"id":"p","name":"项目","path":"/work"},{"id":"other-p","name":"项目","path":"/other"}]""")
                        "/api/machines/far/projects/other-p/workspaces" ->
                            reply("""{"workspaces":[{"id":"other-w","projectId":"other-p","path":"/other","isMain":true}]}""")
                        else -> reply("{}").setResponseCode(404)
                    }
                }
            }
            val gateway = client(server)
            render {
                SessionsScreen(gateway, project, workspace, {}, {}, {}, {}, {},
                    onOpenScheduledConversation = { target.set(it) })
            }
            waitText("还没有会话，点下方按钮开始。")
            ui.onNodeWithContentDescription("工作区选项").performClick()
            ui.onNodeWithText("定时任务").performClick()
            waitText("周期检查")
            ui.onNodeWithText("打开会话").assertDoesNotExist()
            ui.onNodeWithText("任务历史").performClick()
            waitText("打开会话")
            ui.onNodeWithText("打开会话").performClick()
            waitText("无法打开此运行对应的会话")
            assertNull(target.get())
            ui.onNodeWithText("打开会话").assertIsEnabled().performClick()
            ui.waitUntil(8000) { target.get() != null }
            val hit = target.get()
            assertEquals("other-p", hit.project.id)
            assertEquals("other-w", hit.workspace.id)
            assertEquals("/other", hit.session.cwd)
            assertEquals("session-target", hit.session.id)
            assertTrue(hit.session.archived)
            assertEquals(2, lookups.get())
            assertTrue(paths.all { it.startsWith("/api/machines/far/") })
            render { }
        }
    }

    @Test fun manageMenuKeepsPluginConfigOnSelectedMachineAndAllowsGateway() {
        MockWebServer().use { server ->
            val patch = LinkedBlockingQueue<JSONObject>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    return when (path) {
                        "/api/machines/far/plugins" -> MockResponse().setBody("""{"plugins":[{"id":"remote-demo","enabled":false}]}""")
                        "/api/plugins" -> MockResponse().setBody("""{"plugins":[{"id":"gateway-demo","enabled":true}]}""")
                        "/api/machines/far/config" -> {
                            if (request.method == "PATCH") patch.add(JSONObject(request.body.readUtf8()))
                            MockResponse().setBody("""{"config":{"plugins":{"remote-demo":{"option":"keep"}}}}""")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val gateway = PiWebClient(ServerProfile("test", server.url("/").toString(), ""))
            val remote = gateway.forMachine("far")
            render { ManageScreen(gateway,remote) {} }
            ui.onNodeWithText("插件").performClick()
            waitText("remote-demo")
            ui.onNode(isToggleable()).performClick()
            val update = checkNotNull(patch.poll(5,TimeUnit.SECONDS)).getJSONObject("set")
                .getJSONObject("plugins").getJSONObject("remote-demo")
            assertTrue(update.getBoolean("enabled"))
            assertEquals("keep",update.getString("option"))
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithText("管理网关本机").performClick()
            ui.onNodeWithText("插件").performClick()
            waitText("gateway-demo")
            render {}
        }
    }

    @Test fun shellStreamQueueToggleAndRecallFromComposer() {
        MockWebServer().use { server ->
            val ws = LinkedBlockingQueue<WebSocket>()
            val startup = ChatStartupTestTrace()
            val actions = LinkedBlockingQueue<Pair<String, JSONObject>>()
            val first = """{"isStreaming":true,"queuedMessages":[{"kind":"steer","text":"队列样例"}]}"""
            val next = first.replace("steer","followUp")
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    startup.request(request)
                    val op = request.requestUrl!!.pathSegments.last()
                    if (op == "events") return socket { startup.mark("fixture WebSocket opened"); ws.add(it) }
                    if (op == "transcript-snapshot") startup.mark("fixture supplied transcript snapshot")
                    if (op == "transcript-snapshot") return MockResponse().setBody("""{"page":{"messages":[{"role":"user","content":"准备"}]},"seq":1}""")
                    if (request.method == "POST") {
                        check(request.path!!.startsWith("/api/machines/far/sessions/s/"))
                        val body = JSONObject(request.body.readUtf8())
                        actions.add(op to body)
                        return MockResponse().setBody(if (body.optString("action") == "toggle") next else "{}")
                    }
                    return MockResponse().setBody(if (op == "commands") "[]" else "{}")
                }
            }
            val gateway = client(server)
            render { ChatScreen(gateway, session, {}) }
            startup.await({ ui.onRoot(useUnmergedTree = true).printToString(maxDepth = 4) }) { waitText("准备") }
            val socket = checkNotNull(ws.poll(3,TimeUnit.SECONDS))
            ui.onNode(hasSetTextAction()).performTextInput("!!echo fixture")
            waitText("执行 Shell · 不加入上下文")
            ui.onNodeWithContentDescription("发送").performClick()
            val shell = checkNotNull(actions.poll(3,TimeUnit.SECONDS))
            assertEquals("shell",shell.first)
            assertEquals("!!echo fixture",shell.second.getString("text"))
            socket.send("""{"seq":2,"type":"shell.start","command":"echo fixture","excludeFromContext":true}""")
            socket.send("""{"seq":3,"type":"shell.chunk","chunk":"输出样例"}""")
            socket.send("""{"seq":4,"type":"shell.end","exitCode":0}""")
            waitText("退出码 0")
            ui.onNodeWithText("输出样例").assertExists()
            socket.send("""{"type":"status.update","seq":5,"status":$first}""")
            waitText("队列 (1)")
            ui.onNodeWithText("发送方式 · 插话").performClick()
            ui.onNode(hasSetTextAction()).performTextInput("下一条")
            ui.onNodeWithContentDescription("发送").performClick()
            val prompt = checkNotNull(actions.poll(3,TimeUnit.SECONDS))
            assertEquals("prompt",prompt.first)
            assertEquals("followUp",prompt.second.getString("streamingBehavior"))
            ui.onNodeWithText("队列 (1)").performClick()
            ui.onNodeWithText("切换").performClick()
            waitText("排队")
            val toggle = checkNotNull(actions.poll(3,TimeUnit.SECONDS)).second
            assertEquals("steer", toggle.getJSONArray("expectedQueue").getJSONObject(0).getString("kind"))
            ui.onNodeWithText("取回").performClick()
            ui.onNodeWithText("确认").performClick()
            val recall = checkNotNull(actions.poll(3,TimeUnit.SECONDS)).second
            assertEquals("edit", recall.getString("action"))
            assertEquals("followUp", recall.getJSONArray("expectedQueue").getJSONObject(0).getString("kind"))
            ui.waitUntil(5000) { ui.onAllNodes(hasSetTextAction() and hasText("队列样例")).fetchSemanticsNodes().isNotEmpty() }
            render {}
        }
    }

    @Test fun archivedReaderRequestsOnlyMessagesWithoutOpeningSocketOrComposer() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"start":0,"total":1,"messages":[{"role":"user","content":"归档内容"}]}"""))
            val gateway = client(server)
            render { ChatScreen(gateway, session.copy(archived=true), {}) }
            waitText("归档内容")
            ui.onNodeWithContentDescription("发送").assertDoesNotExist()
            ui.onNodeWithText("已归档 · 只读").assertExists()
            assertEquals(1,server.requestCount)
            assertEquals("/api/machines/far/sessions/s/messages",server.takeRequest().requestUrl!!.encodedPath)
            render {}
        }
    }

    @Test fun privateCardUsesWorkspacePluginAndCanCancelWithoutChatPrompt() {
        MockWebServer().use { server ->
            val calls = LinkedBlockingQueue<String>()
            val record = """{"requestId":"00000000-0000-0000-0000-000000000000","sessionId":"s","status":"waiting","purpose":"测试","destination":"fixture.txt"}"""
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val op = request.requestUrl!!.pathSegments.last()
                    return when (op) {
                        "events" -> socket()
                        "transcript-snapshot" -> MockResponse().setBody("""{"page":{"messages":[{"role":"toolResult","toolName":"request_private_input","details":{"privateInput":$record}}]},"seq":1}""")
                        "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"private-input","pairedRequestVersion":1,"backendRevision":"r"}]}""")
                        "commands" -> MockResponse().setBody("[]")
                        else -> {
                            if (request.method != "POST") return MockResponse().setBody("{}")
                            calls.add(op)
                            check(request.path!!.contains("/far/paired-plugin-backends/private-input/projects/p/workspaces/w/"))
                            val result = if (op=="cancel") record.replace("waiting","cancelled") else record
                            MockResponse().setBody("""{"record":$result,"active":true,"delivered":true}""")
                        }
                    }
                }
            }
            val gateway = client(server)
            render { ChatScreen(gateway,session,{},workspace=workspace) }
            ui.waitUntil(7000) { ui.onAllNodes(hasText("输入私密值") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("输入私密值").performClick()
            waitText("确认私密文件")
            ui.onNodeWithText("返回").performClick()
            ui.onNodeWithText("取消请求").performClick()
            waitText("已取消")
            assertEquals(listOf("status","cancel"),calls.toList())
            render {}
        }
    }
}
