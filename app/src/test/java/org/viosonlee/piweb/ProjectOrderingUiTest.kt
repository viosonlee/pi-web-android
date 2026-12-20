package org.viosonlee.piweb

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectOrderingUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun longPressDragPersistsAndRestoresProjectOrder() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> MockResponse().setBody(
                        """[{"id":"a","name":"项目甲","path":"/a"},{"id":"b","name":"项目乙","path":"/b"}]""")
                    "/api/machines/local/projects/a/workspaces",
                    "/api/machines/local/projects/b/workspaces" -> MockResponse().setBody("""{"workspaces":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val prefs = ui.activity.getSharedPreferences("project-order", Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            fun show() {
                ui.runOnUiThread {
                    ui.activity.setContent { PiWebTheme { Surface {
                        ProjectsScreen(client, client, "fixture", {}, {}, { _, _ -> }, {})
                    } } }
                }
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText("项目乙").fetchSemanticsNodes().isNotEmpty()
                }
            }
            show()
            val first = ui.onNodeWithContentDescription("长按拖动排序：项目甲")
            val second = ui.onNodeWithContentDescription("长按拖动排序：项目乙")
            val delta = first.fetchSemanticsNode().boundsInRoot.center.y -
                second.fetchSemanticsNode().boundsInRoot.center.y
            second.performTouchInput {
                down(center)
                advanceEventTime(700)
                moveBy(Offset(0f, delta))
            }
            ui.waitForIdle()
            second.performTouchInput { up() }
            ui.waitUntil(5000) {
                parseProjectOrder(prefs.getString(client.projectOrderScope, null)) == listOf("b", "a")
            }
            assertEquals(listOf("b", "a"), parseProjectOrder(prefs.getString(client.projectOrderScope, null)))
            ui.runOnUiThread { ui.activity.setContent {} }
            show()
            assertTrue(ui.onNodeWithText("项目乙").fetchSemanticsNode().boundsInRoot.top <
                ui.onNodeWithText("项目甲").fetchSemanticsNode().boundsInRoot.top)
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
