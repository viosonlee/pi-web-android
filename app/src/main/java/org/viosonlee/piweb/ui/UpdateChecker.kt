package org.viosonlee.piweb.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.viosonlee.piweb.BuildConfig
import org.viosonlee.piweb.api.ServerProfile

@Suppress("DEPRECATION")
private fun PackageInfo.identity(): ApkIdentity {
    val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    val code = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    return ApkIdentity(packageName, code, certificates.orEmpty().map { it.toCharsString() }.toSet())
}

@Suppress("DEPRECATION")
private fun verifyApk(context: Context, file: File, code: Int) {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val pm = context.packageManager
    val installed = pm.getPackageInfo(context.packageName, flags)
    val downloaded = checkNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags)) { "无法读取安装包或签名" }
    verifyUpgrade(installed.identity(), downloaded.identity(), code)
}

private fun installApk(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })
}

@Composable
internal fun UpdateChecker(
    profile: ServerProfile,
    manual: Boolean,
    candidate: UpdateWorkspace?,
    http: OkHttpClient = remember { OkHttpClient() },
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(prefs.getString("url", BuildConfig.UPDATE_FEED_URL).orEmpty()) }
    var workspace by remember {
        mutableStateOf(prefs.getString("workspace", null)?.let { runCatching { UpdateWorkspace.decode(it) }.getOrNull() })
    }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var available by remember { mutableStateOf<UpdateInfo?>(null) }
    val feed = remember(workspace, profile, http) { UpdateFeed(workspace, profile, http) }

    suspend fun checkNow() {
        checking = true
        message = null
        try {
            when (val result = feed.checkForUpdateResult(url.trim(), BuildConfig.VERSION_CODE)) {
                is UpdateResult.Available -> available = result.info
                is UpdateResult.Failed -> if (manual || result.actionable) message = result.reason
                UpdateResult.UpToDate -> if (manual) message = "已是最新版本"
                UpdateResult.Disabled -> if (manual) message = "已关闭自动更新"
            }
        } finally {
            checking = false
        }
    }

    LaunchedEffect(Unit) { if (!manual) checkNow() }

    val info = available
    if (info != null) {
        UpdatePrompt(info, feed, dismiss)
    } else if (manual) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("应用更新 · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("保存后启动时自动检查，安装前会询问。")
                    workspace?.let { selected ->
                        Text("私有工作区：${selected.server} · ${selected.machine} / ${selected.project} / ${selected.workspace}")
                        TextButton(enabled = !checking, onClick = { workspace = null; message = null }) { Text("改用 HTTPS 地址") }
                    } ?: OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; message = null },
                        enabled = !checking,
                        singleLine = true,
                        label = { Text("HTTPS 更新清单地址") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    if (candidate == null) {
                        Text("也可进入项目工作区，选择「应用更新」绑定私有目录。")
                    } else if (candidate != workspace) {
                        TextButton(enabled = !checking, onClick = { workspace = candidate; message = null }) {
                            Text("使用此工作区的 pi-web-updates 目录")
                        }
                    }
                    TextButton(enabled = !checking, onClick = {
                        prefs.edit().clear().putString("url", "").apply()
                        workspace = null
                        url = ""
                        message = "已关闭自动更新"
                    }) { Text("关闭自动更新") }
                    message?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(enabled = !checking, onClick = {
                    val selected = workspace
                    val address = if (selected == null) url.trim() else ""
                    if (selected == null && !validUpdateUrl(address)) {
                        message = "请输入不含凭据、查询参数或片段的 HTTPS 地址"
                    } else {
                        prefs.edit().putString("url", address).putString("workspace", selected?.encode()).apply()
                        scope.launch { checkNow() }
                    }
                }) { Text(if (checking) "正在检查…" else "保存并检查更新") }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("关闭") } },
        )
    } else if (message != null) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("更新检查失败") },
            text = { Text(message.orEmpty()) },
            confirmButton = { TextButton(onClick = dismiss) { Text("知道了") } },
        )
    }
}

@Composable
private fun UpdatePrompt(info: UpdateInfo, feed: UpdateFeed, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("新版本 ${info.tag}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (info.notes.isNotBlank()) Text(info.notes)
                if (downloading) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                error?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !downloading, onClick = {
                scope.launch {
                    try {
                        if (!context.packageManager.canRequestPackageInstalls()) {
                            error = "允许安装此来源的应用后，请返回并再次点「立即更新」"
                            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                            return@launch
                        }
                        downloading = true
                        progress = 0f
                        error = null
                        val file = feed.downloadApk(context.cacheDir, info, { verifyApk(context, it, info.versionCode) }) {
                            withContext(Dispatchers.Main) { progress = it }
                        }
                        installApk(context, file)
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalStateException) {
                        error = e.message
                    } catch (_: Exception) {
                        error = "下载或启动安装失败，请检查网络、存储空间和安装权限"
                    } finally {
                        downloading = false
                    }
                }
            }) { Text(if (downloading) "下载中" else "立即更新") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(if (downloading) "取消" else "稍后") } },
    )
}
