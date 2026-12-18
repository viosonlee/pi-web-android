package org.viosonlee.piweb.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.filePreviewBytes
import java.io.File

// プレビュー取得の上限。超えたら取得を打ち切って明示する。
private const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
private const val MAX_PDF_BYTES = 50L * 1024 * 1024

// 画像デコード後の最大辺。サンプリングでメモリを抑える。
private const val MAX_IMAGE_DIMENSION = 2048

// PDF のプレビュー上限ページ数。超過分は件数を明示して切り捨てる。
private const val MAX_PDF_PAGES = 100

// PDF 1 ページの描画幅（px）。高さは縦横比で決まる。
private const val PDF_PAGE_WIDTH = 1080

/**
 * 画像プレビュー。file JSON の content は画像では空のため、
 * 認証付き file/preview から生バイト列を取り、バックグラウンドで
 * サンプリング付きデコードをする。
 */
@Composable
fun ImagePreview(client: PiWebClient, projectId: String, workspaceId: String, path: String) {
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }

    LaunchedEffect(client, projectId, workspaceId, path) {
        loading = true
        error = null
        try {
            bitmap = withContext(Dispatchers.IO) {
                val bytes = client.filePreviewBytes(projectId, workspaceId, path, MAX_IMAGE_BYTES)
                decodeSampled(bytes)
                    ?: throw IllegalStateException("图片解码失败（格式不受支持或文件损坏）")
            }
        } catch (e: Exception) {
            error = e.message ?: "图片加载失败"
        }
        loading = false
    }

    when {
        loading -> LoadingBox()
        error != null -> Text("错误：$error", modifier = Modifier.padding(16.dp))
        bitmap != null -> Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        )
    }
}

/** 寸法だけ先に読んで inSampleSize を決め、最大辺 MAX_IMAGE_DIMENSION 以下でデコードする。 */
private fun decodeSampled(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_IMAGE_DIMENSION ||
        bounds.outHeight / (sample * 2) >= MAX_IMAGE_DIMENSION
    ) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/**
 * PDF プレビュー。バイト列を一時ファイルへ落として PdfRenderer を開き、
 * ページは LazyColumn で表示分だけ遅延描画する（全ページ一括保持しない）。
 */
@Composable
fun PdfPreview(client: PiWebClient, projectId: String, workspaceId: String, path: String) {
    val context = LocalContext.current
    var renderer by remember(path) { mutableStateOf<PdfRenderer?>(null) }
    var tempFile by remember(path) { mutableStateOf<File?>(null) }
    var pageCount by remember(path) { mutableStateOf(0) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }

    LaunchedEffect(client, projectId, workspaceId, path) {
        loading = true
        error = null
        try {
            val opened = withContext(Dispatchers.IO) {
                val bytes = client.filePreviewBytes(projectId, workspaceId, path, MAX_PDF_BYTES)
                val file = File.createTempFile("preview-", ".pdf", context.cacheDir)
                var openedRenderer: PdfRenderer? = null
                try {
                    file.writeBytes(bytes)
                    val descriptor =
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    openedRenderer = PdfRenderer(descriptor)
                    // 取得中に画面を離れていたら、開いた資源を閉じてから中断する。
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    file to openedRenderer
                } catch (e: Exception) {
                    runCatching { openedRenderer?.close() }
                    file.delete()
                    throw e
                }
            }
            tempFile = opened.first
            renderer = opened.second
            pageCount = opened.second.pageCount
        } catch (e: Exception) {
            error = e.message ?: "PDF 加载失败"
        }
        loading = false
    }

    // 画面を離れたら renderer と一時ファイルを必ず閉じる・消す。
    DisposableEffect(path) {
        onDispose {
            runCatching { renderer?.close() }
            tempFile?.delete()
        }
    }

    when {
        loading -> LoadingBox()
        error != null -> Text("错误：$error", modifier = Modifier.padding(16.dp))
        renderer != null -> Column(modifier = Modifier.fillMaxSize()) {
            if (pageCount > MAX_PDF_PAGES) {
                Text(
                    "共 $pageCount 页，仅预览前 $MAX_PDF_PAGES 页",
                    modifier = Modifier.padding(12.dp),
                )
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(minOf(pageCount, MAX_PDF_PAGES)) { index ->
                    PdfPageImage(renderer!!, index)
                }
            }
        }
    }
}

/** 1 ページ分の遅延描画。PdfRenderer はスレッドセーフでないため直列化する。 */
@Composable
private fun PdfPageImage(renderer: PdfRenderer, index: Int) {
    val bitmap by produceState<Bitmap?>(null, renderer, index) {
        var failed = false
        value = withContext(Dispatchers.IO) {
            runCatching {
                synchronized(renderer) {
                    renderer.openPage(index).use { page ->
                        val width = PDF_PAGE_WIDTH
                        val height = minOf((page.height.toFloat() / page.width * width).toInt(), 4000)
                            .coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }.getOrElse { failed = true; null }
        }
        if (failed) value = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }
    val current = bitmap
    if (current != null && current.width == 1 && current.height == 1) {
        Text("本页渲染失败", modifier = Modifier.padding(24.dp))
    } else if (current == null) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }
    } else {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun LoadingBox() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}
