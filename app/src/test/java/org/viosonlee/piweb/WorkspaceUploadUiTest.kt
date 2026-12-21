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
            showFiles(server, uploadsFolder = "workspace/preferred")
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
            ui.onNodeWithText("workspace/preferred", substring = false).assertExists()
            ui.onNode(hasText("目标目录") and hasSetTextAction()).performTextReplacement("   ")
            ui.onNodeWithText("实际目录：工作区根目录（/）；不覆盖同名文件").assertExists()
            assertTrue(requests.none { it.method == "PUT" })
            ui.onNodeWithText("上传", substring = false).performClick()
            await("上传结果")
            await("已保存")
            // Results arrive per file; the first success does not mean the second upload has finished.
            await("未保存：同名文件已存在，未覆盖。请更换文件名。")
            ui.onNodeWithText("未保存：同名文件已存在，未覆盖。请更换文件名。").assertExists()
            ui.onNodeWithText("完成").performClick()
            await("已保存 1 / 2 个文件")
            ui.waitUntil(5000) { requests.count { it.method == "GET" } >= 2 }
            val writes = requests.filter { it.method == "PUT" }
            assertEquals(listOf("one.bin", "two.bin"), writes.map { it.requestUrl?.queryParameter("path") })
            assertArrayEquals(byteArrayOf(0, 1, -1), writes[0].body.readByteArray())
            assertArrayEquals(byteArrayOf(0, 2, -1), writes[1].body.readByteArray())
            assertTrue(writes.all { it.requestUrl?.queryParameter("createDirs") == "true" })
            assertTrue(writes.all { it.requestUrl?.queryParameter("overwrite") == "false" })
            assertFalse(requests.any { it.requestUrl?.encodedPath == "/api/config" })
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
            ui.onNodeWithText(".pi-web/uploads", substring = false).assertExists()
            ui.onNodeWithText("取消", substring = false).performClick()
            ui.onNodeWithText("确认上传 1 个文件").assertDoesNotExist()
            assertTrue(requests.none { it.method != "GET" })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    @Test fun gatewayDefaultIsEditableAndCreateDirectoriesChoiceIsFrozenForBatch() {
        val one = registerDocuments()
        val two = one.buildUpon().appendPath("two").build()
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = request.requestUrl
                    return when {
                        url?.encodedPath == "/api/config" -> MockResponse().setBody(
                            """{"effectiveConfig":{"uploads":{"defaultFolder":"gateway/uploads"}}}""",
                        )
                        request.method == "PUT" -> MockResponse().setBody(
                            """{"path":"${url?.queryParameter("path")}","created":true}""",
                        )
                        else -> MockResponse().setBody("""{"path":"","entries":[],"truncated":false}""")
                    }
                }
            }
            showFiles(server)
            val launched = openPicker()
            ui.runOnUiThread {
                shadowOf(ui.activity).receiveResult(launched, Activity.RESULT_OK, Intent().apply {
                    clipData = ClipData.newRawUri("fixtures", one).apply { addItem(ClipData.Item(two)) }
                })
            }
            await("确认上传 2 个文件")
            ui.onNodeWithText("gateway/uploads", substring = false).assertExists()
            val target = ui.onNode(hasText("目标目录") and hasSetTextAction())
            for (invalid in listOf("  ../invalid ", " /absolute ", " C:/drive ", " a\\b ")) {
                target.performTextReplacement(invalid)
                ui.onNodeWithText("上传", substring = false).assertIsNotEnabled()
            }
            assertTrue(requests.none { it.method == "PUT" })
            target.performTextReplacement("  Chosen/Quarter  Two  ")
            ui.onNodeWithText("实际目录：相对路径：Chosen/Quarter  Two；不覆盖同名文件").assertExists()
            ui.onNode(hasText("创建缺少的目录") and isToggleable()).assertIsOn().performClick()
            ui.onNodeWithText("上传", substring = false).assertIsEnabled().performClick()
            await("上传结果")
            assertEquals(2, ui.onAllNodesWithText("已保存").fetchSemanticsNodes().size)
            val writes = requests.filter { it.method == "PUT" }
            assertEquals(listOf("Chosen/Quarter  Two/one.bin", "Chosen/Quarter  Two/two.bin"), writes.map { it.requestUrl?.queryParameter("path") })
            assertTrue(writes.all { it.requestUrl?.queryParameter("createDirs") == "false" })
            assertTrue(writes.all { it.requestUrl?.queryParameter("overwrite") == "false" })
            assertEquals(1, requests.count { it.requestUrl?.encodedPath == "/api/config" })
            assertEquals(1, requests.count { it.method == "GET" && it.requestUrl?.encodedPath != "/api/config" })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    @Test fun overwriteRequiresNewConfirmationAndOptionResetsForTheNextBatch() {
        val one = registerDocuments()
        val two = one.buildUpon().appendPath("two").build()
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.requestUrl?.queryParameter("path")
                    return when (request.method) {
                        "PUT" -> MockResponse().setBody("""{"path":"$path","created":${path?.endsWith("two.bin") == true}}""")
                        "GET" -> MockResponse().setBody("""{"path":"","entries":[],"truncated":false}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            showFiles(server, uploadsFolder = "Reports/Sub")
            val launched = openPicker()
            ui.runOnUiThread {
                shadowOf(ui.activity).receiveResult(launched, Activity.RESULT_OK, Intent().apply {
                    clipData = ClipData.newRawUri("fixtures", one).apply { addItem(ClipData.Item(two)) }
                })
            }
            await("确认上传 2 个文件")
            val overwrite = ui.onNode(hasText("允许覆盖本批同名文件") and isToggleable())
            overwrite.assertIsOff().performClick()
            assertTrue(requests.none { it.method == "PUT" })
            ui.onNodeWithText("下一步").performClick()
            await("确认允许覆盖")
            ui.onNodeWithText("工作区内的目标目录：相对路径：Reports/Sub").assertExists()
            ui.onNodeWithText("本批 2 个文件；同名文件可能被替换。").assertExists()
            ui.onNodeWithText("如果同名项是符号链接，可能覆盖同一工作区内其他目录中的文件。").assertExists()
            assertTrue(requests.none { it.method == "PUT" })
            ui.onNodeWithText("返回检查").performClick()
            await("确认上传 2 个文件")
            ui.onNodeWithText("确认允许覆盖").assertDoesNotExist()
            assertTrue(requests.none { it.method == "PUT" })

            ui.onNodeWithText("下一步").performClick()
            ui.onNodeWithText("确认并上传").performClick()
            await("上传结果")
            assertEquals(2, ui.onAllNodesWithText("已保存").fetchSemanticsNodes().size)
            val writes = requests.filter { it.method == "PUT" }
            assertEquals(listOf("Reports/Sub/one.bin", "Reports/Sub/two.bin"), writes.map { it.requestUrl?.queryParameter("path") })
            assertTrue(writes.all { it.requestUrl?.queryParameter("overwrite") == "true" })

            ui.onNodeWithText("完成").performClick()
            val next = openPicker()
            ui.runOnUiThread { shadowOf(ui.activity).receiveResult(next, Activity.RESULT_OK, Intent().setData(one)) }
            await("确认上传 1 个文件")
            overwrite.assertIsOff()
            ui.onNodeWithText("上传", substring = false).assertExists()
            ui.onNodeWithText("取消", substring = false).performClick()
            assertEquals(2, requests.count { it.method == "PUT" })
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    @Test fun uploadResultOpensOnlyFirstConfirmedFileAtItsExactTarget() {
        val one = registerDocuments()
        val two = one.buildUpon().appendPath("two").build()
        val action = "查看首个已保存文件"
        val target = "Reports/Sub/two.bin"
        val cancelledTarget = "Cancelled/one.bin"
        val base = "/api/machines/far/projects/p/workspaces/w"
        val preview = "这份正文从已保存路径重新读取"
        val releaseCancelledResponse = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val url = checkNotNull(request.requestUrl)
                    val path = url.queryParameter("path")
                    return when (request.method to url.encodedPath) {
                        "PUT" to "$base/file" -> when (path) {
                            cancelledTarget -> {
                                if (!releaseCancelledResponse.await(12, java.util.concurrent.TimeUnit.SECONDS))
                                    MockResponse().setResponseCode(504)
                                else MockResponse().setBody("""{"path":"$cancelledTarget","created":true}""")
                            }
                            // A successful status alone is not a receipt. This path mismatch must never be followed.
                            "Reports/Sub/one.bin" -> MockResponse().setBody("""{"path":"Reports/Sub/wrong.bin","created":true}""")
                            target -> MockResponse().setBody("""{"path":"$target","created":true}""")
                            else -> MockResponse().setResponseCode(404)
                        }
                        "GET" to "$base/file" -> if (path == target) {
                            MockResponse().setBody("""{"path":"$target","binary":false,"content":"$preview"}""")
                        } else MockResponse().setResponseCode(404)
                        "GET" to "$base/tree" -> if (path == "Reports/Sub") {
                            MockResponse().setBody("""{"path":"Reports/Sub","entries":[{"name":"同目录文件","path":"Reports/Sub/sibling.txt","type":"file"}]}""")
                        } else MockResponse().setBody("""{"path":"","entries":[],"truncated":false}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }

            fun fileReads() = requests.filter {
                it.method == "GET" && it.requestUrl?.encodedPath?.endsWith("/file") == true
            }

            try {
                showFiles(server, uploadsFolder = "Reports/Sub")
                val first = openPicker()
                ui.runOnUiThread {
                    shadowOf(ui.activity).receiveResult(first, Activity.RESULT_OK, Intent().setData(one))
                }
                await("确认上传 1 个文件")
                ui.onNode(hasText("目标目录") and hasSetTextAction()).performTextReplacement("Cancelled")
                ui.onNodeWithText("上传", substring = false).performClick()
                ui.waitUntil(10000) { requests.any { it.method == "PUT" && it.requestUrl?.queryParameter("path") == cancelledTarget } }
                ui.onNodeWithText("取消上传").performClick()
                await("上传结果")
                ui.onNodeWithText(action).assertDoesNotExist()
                assertTrue(fileReads().isEmpty())
                releaseCancelledResponse.countDown()
                ui.onNodeWithText("完成").performClick()

                val next = openPicker()
                ui.runOnUiThread {
                    shadowOf(ui.activity).receiveResult(next, Activity.RESULT_OK, Intent().apply {
                        clipData = ClipData.newRawUri("fixtures", one).apply { addItem(ClipData.Item(two)) }
                    })
                }
                await("确认上传 2 个文件")
                ui.onNodeWithText("Reports/Sub", substring = false).assertExists()
                ui.onNodeWithText("上传", substring = false).performClick()
                await("上传结果")
                await("已保存")
                assertTrue(fileReads().isEmpty())

                ui.onNodeWithText(action).assertIsDisplayed().performClick()
                await(preview)
                ui.onNodeWithText(preview).assertIsDisplayed()
                val read = fileReads().single()
                assertEquals("$base/file", read.requestUrl?.encodedPath)
                assertEquals(target, read.requestUrl?.queryParameter("path"))
                ui.onNodeWithContentDescription("返回").performClick()
                await("同目录文件")
                ui.onNodeWithText("同目录文件").assertIsDisplayed()
                assertTrue(requests.any {
                    it.method == "GET" && it.requestUrl?.encodedPath == "$base/tree" &&
                        it.requestUrl?.queryParameter("path") == "Reports/Sub"
                })
                assertEquals(1, fileReads().size)
                val writes = requests.filter { it.method == "PUT" }
                assertEquals(listOf(cancelledTarget, "Reports/Sub/one.bin", target), writes.map { it.requestUrl?.queryParameter("path") })
                assertTrue(writes.all { it.requestUrl?.encodedPath == "$base/file" && it.requestUrl?.queryParameter("overwrite") == "false" })
            } finally {
                releaseCancelledResponse.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

    @Test fun delayedUploadPreviewDoesNotReplaceANewFileNameDialog() {
        withUploadReveal(previewHeld = true) { fixture ->
            await("父目录文件")
            ui.onNodeWithContentDescription("新建").performClick()
            ui.onNodeWithText("新建文件", substring = false).performClick()
            val name = ui.onNode(hasSetTextAction())
            name.performTextInput("仍在输入.txt")
            name.assertTextContains("仍在输入.txt")

            fixture.releasePreview.countDown()
            assertTrue(fixture.previewReturned.await(3, java.util.concurrent.TimeUnit.SECONDS))
            // Continue checking after the delayed response may be delivered; one immediate
            // negative assertion could otherwise run before a regressed client applies it.
            assertThrows(ComposeTimeoutException::class.java) {
                ui.waitUntil(1500) {
                    ui.onAllNodesWithText(fixture.previewText).fetchSemanticsNodes().isNotEmpty() ||
                        ui.onAllNodes(hasSetTextAction() and hasText("仍在输入.txt")).fetchSemanticsNodes().isEmpty()
                }
            }
            name.assertTextContains("仍在输入.txt")
            ui.onNodeWithText("取消", substring = false).performClick()
            ui.onNodeWithText("父目录文件").assertIsDisplayed()
            ui.onNodeWithText(fixture.previewText).assertDoesNotExist()
        }
    }

    @Test fun failedTargetTreeDoesNotExposeRootRowsWhileUploadPreviewIsPending() {
        withUploadReveal(previewHeld = true, treeFails = true) { fixture ->
            ui.waitUntil(10000) {
                ui.onAllNodesWithText("错误：", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("Sub", substring = false).assertExists()
            ui.onNodeWithText("根目录旧文件").assertDoesNotExist()
            ui.onNodeWithText(fixture.previewText).assertDoesNotExist()
        }
    }

    @Test fun uploadedFileReadWithoutPathCannotOpenTheEditor() {
        withUploadReveal(omitPreviewPath = true) { fixture ->
            ui.waitUntil(10000) {
                ui.onAllNodesWithText("错误：", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            await("父目录文件")
            ui.onNodeWithText("父目录文件").assertIsDisplayed()
            ui.onNodeWithText(fixture.previewText).assertDoesNotExist()
            ui.onNodeWithText("编辑", substring = false).assertDoesNotExist()
        }
    }

    private class UploadRevealFixture {
        val folder = "Reports/Sub"
        val path = "$folder/one.bin"
        val previewText = "延迟返回的文件内容"
        val releasePreview = java.util.concurrent.CountDownLatch(1)
        val previewReturned = java.util.concurrent.CountDownLatch(1)
        val requests = CopyOnWriteArrayList<RecordedRequest>()
    }

    private fun withUploadReveal(
        previewHeld: Boolean = false,
        treeFails: Boolean = false,
        omitPreviewPath: Boolean = false,
        verify: (UploadRevealFixture) -> Unit,
    ) {
        val fixture = UploadRevealFixture()
        val one = registerDocuments()
        val base = "/api/machines/far/projects/p/workspaces/w"
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    fixture.requests += request
                    val url = checkNotNull(request.requestUrl)
                    val path = url.queryParameter("path")
                    return when (request.method to url.encodedPath) {
                        "PUT" to "$base/file" -> if (path == fixture.path) {
                            MockResponse().setBody("""{"path":"$path","created":true}""")
                        } else MockResponse().setResponseCode(405)
                        "GET" to "$base/tree" -> when (path) {
                            "" -> MockResponse().setBody(
                                """{"path":"","entries":[{"name":"根目录旧文件","path":"root-only.txt","type":"file"}]}""",
                            )
                            fixture.folder -> if (treeFails) {
                                MockResponse().setResponseCode(500).setBody("""{"error":"目标目录读取失败"}""")
                            } else MockResponse().setBody(
                                """{"path":"$path","entries":[{"name":"父目录文件","path":"$path/sibling.txt","type":"file"}]}""",
                            )
                            else -> MockResponse().setResponseCode(404)
                        }
                        "GET" to "$base/file" -> if (path == fixture.path) {
                            if (previewHeld && !fixture.releasePreview.await(25, java.util.concurrent.TimeUnit.SECONDS)) {
                                return MockResponse().setResponseCode(504)
                            }
                            val body = org.json.JSONObject().put("content", fixture.previewText).put("binary", false)
                            if (!omitPreviewPath) body.put("path", fixture.path)
                            MockResponse().setBody(body.toString()).also { fixture.previewReturned.countDown() }
                        } else MockResponse().setResponseCode(404)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            try {
                showFiles(server, uploadsFolder = fixture.folder)
                await("根目录旧文件")
                val launched = openPicker()
                ui.runOnUiThread {
                    shadowOf(ui.activity).receiveResult(launched, Activity.RESULT_OK, Intent().setData(one))
                }
                await("确认上传 1 个文件")
                ui.onNodeWithText("上传", substring = false).performClick()
                await("上传结果")
                ui.onNodeWithText("查看首个已保存文件").performClick()
                ui.waitUntil(10000) {
                    fixture.requests.any {
                        it.method == "GET" && it.requestUrl?.encodedPath == "$base/file" &&
                            it.requestUrl?.queryParameter("path") == fixture.path
                    }
                }
                verify(fixture)
                // No name-dialog submission or other write, and no replay of the one explicit fake upload.
                val writes = fixture.requests.filter { it.method != "GET" }
                assertEquals(1, writes.size)
                assertEquals("PUT", writes.single().method)
                assertEquals(fixture.path, writes.single().requestUrl?.queryParameter("path"))
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                fixture.releasePreview.countDown()
            }
        }
    }

    private fun openPicker(): Intent {
        ui.onNodeWithContentDescription("新建").performClick()
        ui.onNodeWithText("上传文件").performClick()
        return requireNotNull(shadowOf(ui.activity).nextStartedActivityForResult).intent
    }

    private fun showFiles(server: MockWebServer, uploadsFolder: String? = null) {
        val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "fixture")).forMachine("far")
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            FilesScreen(client, Project("p", "测试", "/repo"), Workspace("w", "p", "/repo", "main", true, uploadsFolder = uploadsFolder)) {}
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
