package org.viosonlee.piweb

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.PiWebTheme
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class WorkspaceDownloadUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun downloadsFromFileMenuAndUsesSystemSavePickerWithoutLeavingACancelledFile() {
        MockWebServer().use { server ->
            val downloads = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "tree" -> MockResponse().setBody("""{"entries":[{"name":"fixture.bin","path":"fixture.bin","type":"file","size":4}]}""")
                    "preview" -> {
                        check(request.requestUrl?.queryParameter("download") == "1")
                        check(request.requestUrl?.queryParameter("path") == "fixture.bin")
                        downloads.incrementAndGet()
                        MockResponse().setHeader("Content-Disposition", "attachment; filename=fixture.bin").setBody("data")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture"))
            fun await(label: String) = ui.waitUntil(7000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            ui.runOnUiThread {
                ui.activity.setContent { PiWebTheme { Surface {
                    FilesScreen(client, Project("p", "测试", "/repo"), Workspace("w", "p", "/repo", "工作区", true)) {}
                } } }
            }
            await("fixture.bin")
            ui.onNodeWithContentDescription("文件操作").performClick()
            ui.onNodeWithText("下载到设备").performClick()
            await("选择保存位置")
            assertEquals(1, downloads.get())
            ui.onNodeWithText("保存文件").performClick()

            val shadow = shadowOf(ui.activity)
            val launched = shadow.nextStartedActivityForResult
            assertNotNull(launched)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.intent.action)
            assertEquals("fixture.bin", launched.intent.getStringExtra(Intent.EXTRA_TITLE))
            ui.runOnUiThread { shadow.receiveResult(launched.intent, Activity.RESULT_CANCELED, null) }
            await("已取消保存")
            assertEquals(0, ui.activity.cacheDir.listFiles().orEmpty().count { it.name.startsWith("pi-workspace-download-") })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
