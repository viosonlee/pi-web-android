package org.viosonlee.piweb

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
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
class SessionBrowserLinkUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun onlyCopiesTheSelectedSessionsScopedBrowserLinkWithoutOpeningOrFetchingIt() {
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return if (request.requestUrl?.encodedPath == "/mount/api/machines/remote%20one/sessions") {
                        MockResponse().setBody("""[
                          {"id":"current +id","cwd":"/work","name":"同名会话","archived":false,"persisted":true},
                          {"id":"archived %id","cwd":"/work","name":"同名会话","archived":true}
                        ]""".trimIndent())
                    } else MockResponse().setResponseCode(404)
                }
            }
            val base = server.url("/mount/").toString()
            val client = PiWebClient(ServerProfile("fixture", base, "pi_auth=fixture")).forMachine("remote one")
            var opened = false
            ui.runOnUiThread {
                ui.activity.setContent {
                    PiWebTheme { Surface {
                        SessionsScreen(
                            client, Project("p", "项目测试", "/work"), Workspace("w", "p", "/work", "main", true),
                            onBack = {}, onOpenSession = { opened = true }, onUpdates = {},
                            onOpenFiles = {}, onOpenTerminal = {},
                        )
                    } }
                }
            }
            try {
                ui.waitUntil(7000) {
                    runCatching { ui.onNodeWithContentDescription("会话操作").assertIsEnabled() }.isSuccess
                }
                val before = requests.toList()
                assertTrue(before.any { it.requestUrl?.queryParameter("cwd") == "/work" })

                ui.onNodeWithContentDescription("会话操作").performClick()
                ui.onNodeWithText("复制会话链接", substring = false).performClick()
                assertClipboard("${base}?machine=remote+one&session=current+%2Bid&view=chat")

                ui.onNodeWithText("已归档", substring = false).performClick()
                ui.onNodeWithContentDescription("会话操作").performClick()
                ui.onNodeWithText("复制会话链接", substring = false).performClick()
                assertClipboard("${base}?machine=remote+one&session=archived+%25id&view=chat")

                assertFalse(opened)
                assertTrue(requests.drop(before.size).all { request ->
                    request.requestUrl?.encodedPath in setOf(
                        "/mount/api/machines/remote%20one/sessions",
                        "/mount/api/machines/remote%20one/sessions/unread",
                        "/mount/api/machines/remote%20one/navigation/projects/p/workspaces/w/session-pins",
                    )
                })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    private fun assertClipboard(expected: String) = ui.runOnUiThread {
        val clip = requireNotNull(ui.activity.getSystemService(ClipboardManager::class.java)?.primaryClip)
        assertEquals(1, clip.itemCount)
        assertEquals(expected, clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }
}
