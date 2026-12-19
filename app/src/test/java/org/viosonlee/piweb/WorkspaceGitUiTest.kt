package org.viosonlee.piweb

import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
            val stagedDiff = "@@ -22 +23 @@\n-staged-context\n+staged-content\n"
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
            ui.onNodeWithText("22").assertExists()
            ui.waitUntil(7000) {
                ui.onNodeWithText("+staged-content").fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.Text).orEmpty().any { formatted ->
                        formatted.spanStyles.any { formatted.text.substring(it.start, it.end) == "n" }
                    }
            }
            ui.onNodeWithText("-working-tree-content").assertDoesNotExist()
            assertEquals(listOf(false, true), modes.toList())
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
    @Test fun treeAndListKeepSubmodulePointerAndNestedFileSelectableAtTheirOriginalPaths() {
        MockWebServer().use { server ->
            val requested = CopyOnWriteArrayList<Pair<String, Boolean>>()
            val unsupported = CopyOnWriteArrayList<String>()
            val route = "/api/paired-plugin-backends/git/projects/p/workspaces/w"
            val pointer = "vendor"
            val child = "vendor/nested/new name.kt"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/pi-web-plugins/manifest.json" -> MockResponse().setBody(
                        """{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"fixture-r"}]}""")
                    "$route/status" -> MockResponse().setBody("""
                        {"isGitRepo":true,"branch":"main","submodules":["vendor"],"files":[
                          {"path":"vendor","index":"modified","workingTree":"unmodified","submoduleFromCommit":"aaaaaaa","submoduleToCommit":"bbbbbbb"},
                          {"path":"vendor/nested/new name.kt","oldPath":"vendor/nested/old name.kt","index":"added","workingTree":"renamed"}
                        ]}
                    """.trimIndent())
                    "$route/diff" -> {
                        val input = JSONObject(request.body.readUtf8()).getJSONObject("input")
                        val path = input.getString("path")
                        val staged = input.getBoolean("staged")
                        requested += path to staged
                        val line = if (path == pointer) "+pointer diff" else "+nested diff"
                        MockResponse().setBody(JSONObject().put("path", path).put("staged", staged)
                            .put("diff", "@@ -0,0 +1 @@\n$line\n").put("truncated", false).toString())
                    }
                    else -> {
                        unsupported += request.path.orEmpty()
                        MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val project = Project(id = "p", name = "Git Fixture", path = "/repo")
            val workspace = Workspace(id = "w", projectId = "p", label = "Git Fixture", path = "/repo", isMain = true)
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface { WorkspaceGitScreen(client, project, workspace) {} } } }
            }
            fun await(label: String) = ui.waitUntil(7000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            await("vendor")
            ui.onNodeWithText("vendor").performClick()
            ui.onNodeWithText("nested/new name.kt").assertExists()
            ui.onNodeWithText("树形").performClick()
            ui.onNodeWithText("nested/new name.kt").assertDoesNotExist()
            ui.onNodeWithText("全部展开").performClick()
            ui.onNodeWithText("aaaaaaa → bbbbbbb").performClick()
            await("+pointer diff")
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithText("全部折叠").performClick()
            ui.onNodeWithText("new name.kt").assertDoesNotExist()
            ui.onNodeWithText("vendor").performClick()
            ui.onNodeWithText("nested").performClick()
            ui.onNodeWithText("原路径：vendor/nested/old name.kt").assertExists()
            ui.onNodeWithText("new name.kt").performClick()
            await("+nested diff")
            assertEquals(listOf(pointer to true, child to false), requested.toList())
            assertEquals(emptyList<String>(), unsupported.toList())
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

}
