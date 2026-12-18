package org.viosonlee.piweb.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.viosonlee.piweb.BuildConfig
import java.io.File

/** GitHub Releases から最新版を確認し、APK をダウンロードしてインストール画面を開く。 */
private const val RELEASES_API =
    "https://api.github.com/repos/viosonlee/pi-web-android/releases/latest"

data class UpdateInfo(val tag: String, val versionCode: Int, val apkUrl: String, val notes: String)

sealed interface UpdateResult {
    data class Available(val info: UpdateInfo) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

suspend fun checkForUpdateResult(): UpdateResult = withContext(Dispatchers.IO) {
    runCatching {
        val info = checkForUpdate()
        if (info == null) UpdateResult.UpToDate else UpdateResult.Available(info)
    }.getOrElse { UpdateResult.Failed(it.message ?: "检查失败") }
}

suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
    val client = OkHttpClient()
    val request = Request.Builder()
        .url(RELEASES_API)
        .header("Accept", "application/vnd.github+json")
        .build()
    client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IllegalStateException("更新源不可访问：HTTP ${response.code}（仓库私有或无发布）")
        val root = JSONObject(response.body?.string() ?: return@withContext null)
        val tag = root.optString("tag_name")
        // タグ形式 v<versionName>-<versionCode>、例 v0.2.2-5
        val code = tag.substringAfterLast('-').toIntOrNull() ?: return@withContext null
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        val assets = root.optJSONArray("assets") ?: return@withContext null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name").endsWith(".apk")) {
                apkUrl = asset.optString("browser_download_url")
                break
            }
        }
        val url = apkUrl ?: return@withContext null
        UpdateInfo(tag, code, url, root.optString("body"))
    }
}

private suspend fun downloadApk(context: Context, url: String, onProgress: (Float) -> Unit): File =
    withContext(Dispatchers.IO) {
        val client = OkHttpClient()
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("下载失败：HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("空响应")
            val total = body.contentLength()
            val file = File(context.cacheDir, "pi-web-android-update.apk")
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val progress = done.toFloat() / total
                            withContext(Dispatchers.Main) { onProgress(progress) }
                        }
                    }
                }
            }
            file
        }
    }

private fun installApk(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

/** 起動時に一度だけ更新を確認し、新版があればダイアログで案内する。 */
@Composable
fun AutoUpdateCheck() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        when (val result = checkForUpdateResult()) {
            is UpdateResult.Available -> update = result.info
            is UpdateResult.Failed -> error = result.reason
            UpdateResult.UpToDate -> Unit
        }
    }

    val info = update ?: return
    AlertDialog(
        onDismissRequest = { if (!downloading) update = null },
        title = { Text("新版本 ${info.tag}") },
        text = {
            Column {
                if (info.notes.isNotBlank()) Text(info.notes.take(500))
                if (downloading) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
                error?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading,
                onClick = {
                    downloading = true
                    error = null
                    scope.launch {
                        runCatching {
                            val file = downloadApk(context, info.apkUrl) { progress = it }
                            installApk(context, file)
                        }.onFailure { error = it.message }
                        downloading = false
                    }
                },
            ) { Text(if (downloading) "下载中" else "立即更新") }
        },
        dismissButton = {
            TextButton(enabled = !downloading, onClick = { update = null }) { Text("稍后") }
        },
    )
}
