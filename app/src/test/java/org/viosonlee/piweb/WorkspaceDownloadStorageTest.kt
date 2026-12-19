package org.viosonlee.piweb

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.viosonlee.piweb.ui.saveWorkspaceDownload

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class WorkspaceDownloadStorageTest {
    @Test fun copiesBytesIntoSelectedDocumentProvider() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val source = File.createTempFile("download-stage", ".tmp", context.cacheDir)
        val output = File.createTempFile("download-result", ".tmp", context.cacheDir)
        try {
            val bytes = byteArrayOf(0, 0xff.toByte(), 0x7f)
            source.writeBytes(bytes)
            val authority = "org.viosonlee.piweb.testdownload"
            val provider = object : ContentProvider() {
                override fun onCreate(): Boolean = true
                override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                    selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
                override fun getType(uri: Uri): String = "application/octet-stream"
                override fun insert(uri: Uri, values: ContentValues?): Uri? = null
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
                    output, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
                )
            }
            val info = android.content.pm.ProviderInfo().apply {
                this.authority = authority
                name = provider.javaClass.name
                packageName = context.packageName
            }
            provider.attachInfo(context, info)
            ShadowContentResolver.registerProviderInternal(authority, provider)
            saveWorkspaceDownload(context.contentResolver, Uri.parse("content://$authority/document/new"), source)
            assertArrayEquals(bytes, output.readBytes())
        } finally {
            source.delete()
            output.delete()
        }
    }
}
