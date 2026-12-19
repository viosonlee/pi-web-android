package org.viosonlee.piweb.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.MAX_SESSION_IMAGE_BYTES
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.SessionImage
import org.viosonlee.piweb.api.SessionInfo

private val sessionImageSlots = Semaphore(2)

@Composable
internal fun SessionImagePart(client: PiWebClient, session: SessionInfo, media: SessionImage?) {
    if (media == null) {
        Text("无法预览此图片")
        return
    }
    var bitmap by remember(client, session.id, session.cwd, media) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(client, session.id, session.cwd, media) { mutableStateOf(false) }
    var retry by remember(client, session.id, session.cwd, media) { mutableStateOf(0) }
    LaunchedEffect(client, session.id, session.cwd, media, retry) {
        failed = false
        try {
            bitmap = sessionImageSlots.withPermit {
                val bytes = when (media) {
                    is SessionImage.Reference -> client.sessionImage(session, media)
                    is SessionImage.Inline -> withContext(Dispatchers.IO) {
                        Base64.decode(media.data, Base64.DEFAULT)
                    }
                }
                require(bytes.size <= MAX_SESSION_IMAGE_BYTES)
                withContext(Dispatchers.IO) { decodeSessionImage(bytes) }
            }
            failed = bitmap == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val current = bitmap
    when {
        current != null -> Image(
            bitmap = current.asImageBitmap(),
            contentDescription = "聊天图片",
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(vertical = 4.dp),
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
        )
        failed -> TextButton(onClick = { retry++ }) { Text("图片加载失败，重试") }
        else -> Text("正在加载图片…")
    }
}

private fun decodeSessionImage(bytes: ByteArray): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    var sample = 1
    val largestSide = maxOf(options.outWidth, options.outHeight)
    while (largestSide.toLong() > 1280L * sample) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
