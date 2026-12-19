package org.viosonlee.piweb

import android.app.Activity
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h680dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceUploadUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun systemChooserReviewsMultipleFilesThenShowsMixedResultsAndRefreshes() {
        val one = registerDocuments()
        val two = one.buildUpon().appendPath("two").build()
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.requestUrl?.queryParameter("path")
                    return when (request.method) {
                        "PUT" -> if (path == "one.bin") MockResponse().setBody("""{"path":"one.bin","created":true}""")
                            else MockResponse().setResponseCode(400).setBody("""{"error":"File already exists: two.bin"}""")
                        "GET" -> MockResponse().setBody("""{"path":"","entries":[],"truncated":false}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            showFiles(server)
            val shadow = shadowOf(ui.activity)
            val launched = openPicker()
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.action)
            assertTrue(launched.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
            ui.runOnUiThread {
                val selection = ClipData.newRawUri("fixtures", one).apply {
                    addItem(ClipData.Item(two)); addItem(ClipData.Item(one)); addItem(ClipData.Item(Uri.parse("file:///not-chosen")))
                }
                shadow.receiveResult(launched, Activity.RESULT_OK, Intent().apply { clipData = selection })
            }
            await("确认上传 2 个文件")
            assertTrue(requests.none { it.method == "PUT" })
            ui.onNodeWithText("上传", substring = false).performClick()
            await("上传结果")
            await("已保存")
            ui.onNodeWithText("未保存：同名文件已存在，未覆盖。请更换文件名。").assertExists()
            ui.onNodeWithText("完成").performClick()
            await("已保存 1 / 2 个文件")
            ui.waitUntil(5000) { requests.count { it.method == "GET" } >= 2 }
            val writes = requests.filter { it.method == "PUT" }
            assertEquals(listOf("one.bin", "two.bin"), writes.map { it.requestUrl?.queryParameter("path") })
            assertArrayEquals(byteArrayOf(0, 1, -1), writes[0].body.readByteArray())
            assertArrayEquals(byteArrayOf(0, 2, -1), writes[1].body.readByteArray())
            assertTrue(writes.all { it.requestUrl?.encodedPath?.startsWith("/api/machines/far/projects/p/workspaces/w/") == true })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    @Test fun cancelledPickerAndDismissedReviewSendNoUploads() {
        val one = registerDocuments()
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return MockResponse().setBody("""{"path":"","entries":[],"truncated":false}""")
                }
            }
            showFiles(server)
            val shadow = shadowOf(ui.activity)
            val cancelled = openPicker()
            ui.runOnUiThread { shadow.receiveResult(cancelled, Activity.RESULT_CANCELED, null) }
            ui.onNodeWithText("确认上传 1 个文件").assertDoesNotExist()
            val next = openPicker()
            ui.runOnUiThread { shadow.receiveResult(next, Activity.RESULT_OK, Intent().setData(one)) }
            await("确认上传 1 个文件")
            ui.onNodeWithText("取消", substring = false).performClick()
            ui.onNodeWithText("确认上传 1 个文件").assertDoesNotExist()
            assertTrue(requests.none { it.method != "GET" })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    private fun openPicker(): Intent {
        ui.onNodeWithContentDescription("新建").performClick()
        ui.onNodeWithText("上传文件").performClick()
        return requireNotNull(shadowOf(ui.activity).nextStartedActivityForResult).intent
    }

    private fun showFiles(server: MockWebServer) {
        val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "fixture")).forMachine("far")
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            FilesScreen(client, Project("p", "测试", "/repo"), Workspace("w", "p", "/repo", "main", true)) {}
        } } } }
        await("根目录")
    }

    private fun await(text: String) =
        ui.waitUntil(10000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun registerDocuments(): Uri {
        val context = ui.activity.applicationContext
        val authority = "org.viosonlee.piweb.fixture.upload"
        val files = File.createTempFile("upload-fixture", ".bin", context.cacheDir)
        val other = File.createTempFile("upload-fixture", ".bin", context.cacheDir)
        files.writeBytes(byteArrayOf(0, 1, -1))
        other.writeBytes(byteArrayOf(0, 2, -1))
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf(if (uri.lastPathSegment == "two") "two.bin" else "one.bin", 3))
                }
            override fun getType(uri: Uri) = "application/octet-stream"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
                if (uri.lastPathSegment == "two") other else files, ParcelFileDescriptor.MODE_READ_ONLY,
            )
        }
        provider.attachInfo(context, ProviderInfo().apply { this.authority = authority; name = provider.javaClass.name; packageName = context.packageName })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        return Uri.parse("content://$authority/one")
    }
}
