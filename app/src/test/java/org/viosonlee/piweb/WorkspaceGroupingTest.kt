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
}
