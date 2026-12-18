package org.viosonlee.piweb.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

private fun decodeContent(content: String): ByteArray? {
    val raw = content.substringAfter("base64,", content).trim()
    return runCatching { Base64.decode(raw, Base64.DEFAULT) }.getOrNull()
}

@Composable
fun ImagePreview(content: String) {
    val bitmap = remember(content) {
        decodeContent(content)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
    if (bitmap == null) {
        Text("图片解码失败", modifier = Modifier.padding(16.dp))
    } else {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
fun PdfPreview(content: String) {
    val context = LocalContext.current
    val pages = remember(content) {
        val bytes = decodeContent(content) ?: return@remember emptyList<Bitmap>()
        runCatching {
            val file = File(context.cacheDir, "preview.pdf")
            file.writeBytes(bytes)
            val renderer = PdfRenderer(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
            )
            val result = mutableListOf<Bitmap>()
            for (i in 0 until minOf(renderer.pageCount, 20)) {
                val page = renderer.openPage(i)
                val bitmap = Bitmap.createBitmap(
                    page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888,
                )
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                result += bitmap
                page.close()
            }
            renderer.close()
            result
        }.getOrDefault(emptyList())
    }
    if (pages.isEmpty()) {
        Text("PDF 解码失败", modifier = Modifier.padding(16.dp))
    } else {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            pages.forEach { page ->
                Image(
                    bitmap = page.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
        }
    }
}
