package org.viosonlee.piweb

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class IncomingSessionLinkUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun explicitLinkOpensOnlyTheVerifiedRemoteArchivedConversation() {
        MockWebServer().use { server ->
            val gateway = server.url("/pi/").toString().trimEnd('/')
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.requestUrl?.encodedPath
                    return MockResponse().setBody(when (path) {
                        "/pi/api/machines" -> """{"machines":[{"id":"far","kind":"remote","name":"夹具远程机"}]}"""
                        "/pi/api/machines/far/sessions/s/location" -> """{"sessionId":"s","projectId":"p","workspaceId":"w"}"""
                        "/pi/api/machines/far/projects" -> """[{"id":"p","name":"目标项目","path":"/work"}]"""
                        "/pi/api/machines/far/projects/p/workspaces" -> """{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true}]}"""
                        "/pi/api/machines/far/sessions" -> """[{"id":"s","cwd":"/work","name":"归档的目标","archived":true}]"""
                        "/pi/api/machines/far/sessions/s/messages" -> """{"start":0,"total":1,"messages":[{"role":"user","entryId":"e1","content":"目标消息"}]}"""
                        else -> "[]"
                    })
                }
            }
            val prefs = ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE)
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", gateway).putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitUntil { ui.onAllNodesWithText("这台机器没有项目。").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription("切换机器").performClick()
                waitUntil { ui.onAllNodesWithText("夹具远程机").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("本机").performClick()
                ui.onNodeWithContentDescription("项目操作").performClick()
                ui.onNodeWithText("打开会话链接").performClick()
                val field = ui.onNode(hasSetTextAction())
                field.performTextInput("https://fixture-other.example/pi/?machine=far&session=s&view=chat")
                ui.onNodeWithText("打开").performClick()
                ui.onNodeWithText("链接无效，或不属于当前服务器。").assertIsDisplayed()
                assertFalse(requests.any { it.requestUrl?.encodedPath?.endsWith("/location") == true })
                field.performTextClearance()
                field.performTextInput("$gateway/?machine=far&session=s&view=chat")
                ui.onNodeWithText("打开").performClick()
                waitUntil { ui.onAllNodesWithText("目标消息").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("归档的目标").assertIsDisplayed()
                ui.onNodeWithText("已归档 · 只读").assertIsDisplayed()
                assertEquals(listOf("/pi/api/machines/far/sessions/s/location"), requests
                    .mapNotNull { it.requestUrl?.encodedPath }.filter { it.endsWith("/location") })
                assertFalse(requests.any { it.requestUrl?.encodedPath?.endsWith("/events") == true })
                assertTrue(requests.filter { it.requestUrl?.encodedPath?.endsWith("/location") == true }
                    .all { it.getHeader("Cookie") == "pi_auth=fixture" })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
            }
        }
    }

    @Test fun cancellingALookupKeepsTheUserOnTheCurrentScreenAfterALateResponse() {
        MockWebServer().use { server ->
            val gateway = server.url("/pi/").toString().trimEnd('/')
            val reached = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return when (request.requestUrl?.encodedPath) {
                        "/pi/api/machines/local/sessions/s/location" -> {
                            reached.countDown()
                            if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS)) MockResponse().setResponseCode(504)
                            else MockResponse().setBody("""{"sessionId":"s","projectId":"p","workspaceId":"w"}""")
                        }
                        "/pi/api/machines" -> MockResponse().setBody("""{"machines":[]}""")
                        else -> MockResponse().setBody("[]")
                    }
                }
            }
            val prefs = ui.activity.getSharedPreferences("servers", Context.MODE_PRIVATE)
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", gateway).putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitUntil { ui.onAllNodesWithText("这台机器没有项目。").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription("项目操作").performClick()
                ui.onNodeWithText("打开会话链接").performClick()
                ui.onNode(hasSetTextAction()).performTextInput("$gateway/?machine=local&session=s&view=chat")
                ui.onNodeWithText("打开").performClick()
                waitUntil { reached.count == 0L }
                ui.onNodeWithText("取消").performClick()
                release.countDown()
                ui.waitForIdle()
                ui.onNodeWithText("这台机器没有项目。").assertIsDisplayed()
                ui.onNodeWithText("打开会话链接").assertDoesNotExist()
                assertTrue(requests.none { it.requestUrl?.encodedPath?.contains("/projects/p/workspaces") == true })
            } finally {
                release.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
            }
        }
    }

    private fun waitUntil(check: () -> Boolean) = ui.waitUntil(8000, check)
}
