package org.viosonlee.piweb

import android.content.ClipboardManager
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
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.WorkspaceGitScreen
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class WorkspaceGitUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun showsBothDiffModesForTheSelectedFileWithoutAWriteOperation() {
        MockWebServer().use { server ->
            val modes = CopyOnWriteArrayList<Boolean>()
            val unstagedDiff = "@@ -18 +17,0 @@\n-working-tree-content\n"
            val stagedDiff = "@@ -22,0 +23 @@\n+staged-content\n"
            val route = "/api/paired-plugin-backends/git/projects/p/workspaces/w"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/pi-web-plugins/manifest.json" -> MockResponse().setBody(
                        """{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"fixture-r"}]}""")
                    "$route/status" -> MockResponse().setBody(
                        """{"isGitRepo":true,"hash":"h","branch":"main","files":[{"path":"dir/changed.txt","index":"added","workingTree":"modified"}]}""")
                    "$route/diff" -> {
                        val input = JSONObject(request.body.readUtf8()).getJSONObject("input")
                        check(input.getString("path") == "dir/changed.txt")
                        val staged = input.getBoolean("staged")
                        modes.add(staged)
                        val change = if (staged) stagedDiff else unstagedDiff
                        MockResponse().setBody(
                            JSONObject().put("path", "dir/changed.txt").put("staged", staged)
                                .put("hash", "d").put("diff", change).put("truncated", false).toString())
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val project = Project(id = "p", name = "Git Fixture", path = "/repo")
            val workspace = Workspace(id = "w", projectId = "p", label = "Git Fixture", path = "/repo", isMain = true)
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    WorkspaceGitScreen(client, project, workspace) {}
                } } }
            }
            fun await(label: String) = ui.waitUntil(7000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            await("dir/changed.txt")
            ui.onNodeWithText("分支：main").assertExists()
            ui.onNodeWithText("dir/changed.txt").performClick()
            await("-working-tree-content")
            ui.onNodeWithText("18").assertExists()
            ui.onNodeWithText("17").assertDoesNotExist()
            ui.onNodeWithText("复制差异正文").performClick()
            ui.runOnUiThread {
                val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
                assertEquals(unstagedDiff, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
            }
            ui.onNodeWithText("已暂存").performClick()
            await("+staged-content")
            ui.onNodeWithText("23").assertExists()
            ui.onNodeWithText("22").assertDoesNotExist()
            ui.onNodeWithText("-working-tree-content").assertDoesNotExist()
            assertEquals(listOf(false, true), modes.toList())
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
