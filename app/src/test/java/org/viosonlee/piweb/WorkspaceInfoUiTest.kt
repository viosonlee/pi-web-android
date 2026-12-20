package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.WorkspaceProviderIdentity
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.SessionsScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-mdpi")
class WorkspaceInfoUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun workspaceMenuInfoResetsWhenMachineChangesEvenWithTheSameWorkspaceIdentity() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return if (request.method == "GET" && request.requestUrl?.encodedPath?.endsWith("/sessions") == true) {
                        MockResponse().setBody("[]")
                    } else MockResponse().setResponseCode(404)
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val remote = gateway.forMachine("far")
            val active = mutableStateOf(remote)
            val project = Project("p", "相同项目", "/same")
            val first = Workspace("w", "p", "/same", "远端视图", false,
                provider = WorkspaceProviderIdentity.Plugin("pi-web.git"))
            val second = Workspace("w", "p", "/same", "本地主目录", true)
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                val client = active.value
                SessionsScreen(client, project, if (client === remote) first else second,
                    onBack = {}, onOpenSession = {}, onUpdates = {}, onOpenFiles = {}, onOpenTerminal = {})
            } } } }
            try {
                openInfo()
                ui.onNodeWithText("远端视图").assertExists()
                ui.onNodeWithText("类型：插件 · pi-web.git").assertExists()
                ui.onNodeWithText("主工作区").assertDoesNotExist()

                ui.runOnUiThread { active.value = gateway }
                ui.waitUntil(8000) { ui.onAllNodesWithText("远端视图").fetchSemanticsNodes().isEmpty() }
                openInfo()
                ui.onNodeWithText("本地主目录").assertExists()
                ui.onNodeWithText("类型：文件夹").assertExists()
                ui.onNodeWithText("主工作区").assertExists()
                ui.onNodeWithText("远端视图").assertDoesNotExist()
                assertTrue(requests.any { it.requestUrl?.encodedPath == "/api/machines/far/sessions" })
                assertTrue(requests.any { it.requestUrl?.encodedPath == "/api/machines/local/sessions" })
                assertTrue(requests.all { it.method == "GET" })
            } finally { ui.runOnUiThread { ui.activity.setContent {} } }
        }
    }

    @Test fun unverifiedIdentityDoesNotPresentLegacyCoercionsAsWorkspaceInfo() {
        val workspace = Workspace("w", "p", "42", "Malformed", true, infoIdentityVerified = false)
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            org.viosonlee.piweb.ui.WorkspaceInfoPanel(Project("p", "Project", "/valid"), workspace) {}
        } } } }
        try {
            ui.onNodeWithText("无法核实当前工作区").assertExists()
            ui.onNodeWithText("42").assertDoesNotExist()
            ui.onNodeWithText("主工作区").assertDoesNotExist()
        } finally { ui.runOnUiThread { ui.activity.setContent {} } }
    }

    private fun openInfo() {
        ui.waitUntil(8000) {
            runCatching { ui.onNodeWithContentDescription("工作区选项").assertIsEnabled() }.isSuccess
        }
        ui.onNodeWithContentDescription("工作区选项").performClick()
        ui.onNodeWithText("工作区信息").performClick()
    }
}
