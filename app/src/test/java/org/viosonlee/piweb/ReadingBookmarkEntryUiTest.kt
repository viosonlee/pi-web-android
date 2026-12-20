package org.viosonlee.piweb

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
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
import org.viosonlee.piweb.ui.BookmarkScope
import org.viosonlee.piweb.ui.ReadingBookmark
import org.viosonlee.piweb.ui.TranscriptBookmarkDisk
import org.viosonlee.piweb.ui.bookmarkEntryKey
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class ReadingBookmarkEntryUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun recreatedActivityUsesTheExactRemoteProjectAndWorkspaceBookmark() {
        MockWebServer().use { server ->
            val gateway = server.url("/").toString().trimEnd('/')
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val id = UUID.randomUUID()
            val target = CompletionTarget(gateway, "far", "p", "w", "/work", "s")
            val binding = BookmarkScope(id, "far", "p", "w", "s", "/work")
            val disk = TranscriptBookmarkDisk(ui.activity.applicationContext)
            val prefs = ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return when (request.requestUrl?.encodedPath) {
                        "/api/machines/far/projects" -> json("""[{"id":"p","name":"阅读位置测试","path":"/work"}]""")
                        "/api/machines/far/projects/p/workspaces" ->
                            json("""{"workspaces":[{"id":"w","projectId":"p","path":"/work","label":"远程目录","isMain":true}]}""")
                        "/api/machines/far/sessions" ->
                            json("""[{"id":"s","cwd":"/work","name":"阅读位置旧会话","archived":true}]""")
                        "/api/machines/far/sessions/s/messages" -> {
                            val rows = JSONArray()
                            repeat(50) { rows.put(JSONObject().put("role", "user")
                                .put("entryId", "e$it").put("content", "阅读-$it")) }
                            json(JSONObject().put("start", 0).put("total", 50).put("messages", rows).toString())
                        }
                        else -> json("[]")
                    }
                }
            }
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", gateway).putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", id.toString()).commit())
                assertTrue(disk.store(binding.copy(machine = "local"), ReadingBookmark.Bottom))
                assertTrue(disk.store(binding.copy(workspace = "other"), ReadingBookmark.Bottom))
                val anchor = checkNotNull(bookmarkEntryKey(binding, "user", "e16"))
                assertTrue(disk.store(binding, ReadingBookmark.Anchor(anchor, 0)))

                ui.activityRule.scenario.recreate()
                open(target, "bookmark-first")
                waitVisible("阅读-16")
                ui.onNodeWithText("已归档 · 只读").assertIsDisplayed()
                ui.onNodeWithContentDescription("发送").assertDoesNotExist()
                assertFalse(ui.onNodeWithText("阅读-49").isDisplayed())
                ui.onNodeWithContentDescription("返回").performClick()
                waitVisible("阅读位置测试")
                ui.activityRule.scenario.recreate()
                open(target, "bookmark-reopened")
                waitVisible("阅读-16")

                assertEquals(2, requests.count { it.requestUrl?.encodedPath == "/api/machines/far/sessions/s/messages" })
                assertTrue(requests.none { it.requestUrl?.queryParameter("before") != null ||
                    it.requestUrl?.encodedPath?.endsWith("/events") == true })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
                disk.purge(id)
            }
        }
    }

    private fun open(target: CompletionTarget, token: String) {
        waitVisible("项目")
        val pending = ui.activity.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
        assertTrue(pending.edit().putString("open:$token", target.encode()).commit())
        val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", token)
        ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
    }

    private fun waitVisible(value: String) {
        ui.waitUntil(8000) {
            ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(value).isDisplayed()
        }
    }

    private fun json(body: String) = MockResponse().setBody(body)
}
