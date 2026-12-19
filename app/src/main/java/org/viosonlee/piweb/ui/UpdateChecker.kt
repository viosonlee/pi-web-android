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

data class UpdateInfo(val tag: String, val versionCode: Int, val apkUrl: String, val notes: String)

sealed interface UpdateResult {
    data class Available(val info: UpdateInfo) : UpdateResult
    data object UpToDate : UpdateResult
    data object Disabled : UpdateResult
    /** actionable は「リリースはあるが壊れている」場合で、起動時に明示する。 */
    data class Failed(val reason: String, val actionable: Boolean = false) : UpdateResult
}

/**
 * 更新確認。タグ解析不能・新版に APK 無し・空応答は「最新」と判定せず Failed にする。
 */
suspend fun checkForUpdateResult(): UpdateResult = withContext(Dispatchers.IO) {
    val feed = BuildConfig.UPDATE_FEED_URL
    if (feed.isBlank()) return@withContext UpdateResult.Disabled
    runCatching {
        val client = OkHttpClient.Builder().followSslRedirects(false).build()
        val request = Request.Builder()
            .url(feed)
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    "更新源不可访问：HTTP ${response.code}（仓库私有或无发布）",
                )
            }
            val body = response.body?.string()
                ?: throw IllegalStateException("更新检查失败：空响应")
            val root = JSONObject(body)
            val tag = root.optString("tag_name")
            // タグ形式 v<versionName>-<versionCode>、例 v0.2.2-5
            val code = tag.substringAfterLast('-').toIntOrNull()
                ?: throw IllegalStateException("无法解析最新版本标签：$tag")
            if (code <= BuildConfig.VERSION_CODE) {
                UpdateResult.UpToDate
            } else {
                val assets = root.optJSONArray("assets")
                var apkUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        if (asset.optString("name").endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url")
                                .takeIf { it.startsWith("https://") }
                            if (apkUrl != null) break
                        }
                    }
                }
                val url = apkUrl
                    ?: throw IllegalStateException("新版本 $tag 没有 APK 安装包，无法更新")
                UpdateResult.Available(UpdateInfo(tag, code, url, root.optString("body")))
            }
        }
    }.getOrElse {
        val message = it.message ?: "更新检查失败"
        // ネットワーク・アクセス不可は起動のたびに邪魔しない。
        // タグ解析不能・APK 無しは「最新」と誤認させないため明示する。
        UpdateResult.Failed(
            message,
            actionable = message.startsWith("无法解析") || message.contains("没有 APK"),
        )
    }
}

private suspend fun downloadApk(context: Context, url: String, onProgress: (Float) -> Unit): File =
    withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder().followSslRedirects(false).build()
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
            is UpdateResult.Failed -> if (result.actionable) error = result.reason
            UpdateResult.UpToDate, UpdateResult.Disabled -> Unit
        }
    }

    // チェック失敗は「最新」と混同しないよう明示する。
    if (update == null) {
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text("更新检查失败") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { error = null }) { Text("知道了") }
                },
            )
        }
        return
    }
    val info = update!!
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
