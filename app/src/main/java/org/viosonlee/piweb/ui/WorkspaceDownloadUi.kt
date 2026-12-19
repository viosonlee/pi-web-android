package org.viosonlee.piweb.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.FileEntry
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.PiWebException
import org.viosonlee.piweb.api.WorkspaceDownloadProgress
import org.viosonlee.piweb.api.downloadWorkspaceFile

internal data class WorkspaceDownloadControl(
    val enabled: Boolean,
    val notice: String?,
    val start: (FileEntry) -> Unit,
)

private data class StagedDownload(val scratch: File, val name: String)

private const val DOWNLOAD_CACHE_PREFIX = "pi-workspace-download-"

private fun suggestedDownloadName(entry: FileEntry): String = entry.name
    .map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
    .joinToString("")
    .take(180)
    .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "download"

private fun downloadCacheFile(directory: File, name: String): File? =
    name.takeIf { it.startsWith(DOWNLOAD_CACHE_PREFIX) && it.endsWith(".tmp") &&
        File(it).name == it }?.let { File(directory, it) }

@Composable
internal fun workspaceDownloadControl(
    client: PiWebClient,
    projectId: String,
    workspaceId: String,
): WorkspaceDownloadControl {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress = remember { MutableStateFlow<WorkspaceDownloadProgress?>(null) }
    var networkJob by remember { mutableStateOf<Job?>(null) }
    var staged by remember { mutableStateOf<StagedDownload?>(null) }
    var pickerScratch by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerName by rememberSaveable { mutableStateOf<String?>(null) }
    val picking = pickerScratch != null
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(context.cacheDir) {
        withContext(Dispatchers.IO) {
            val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            context.cacheDir.listFiles()?.filter { file ->
                file.name != pickerScratch && file.isFile && downloadCacheFile(context.cacheDir, file.name) != null &&
                    file.lastModified() in 1 until expiry
            }?.forEach { it.delete() }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            networkJob?.cancel()
            // Picker-pending files follow the saved picker state; staged files belong to this screen.
            staged?.scratch?.delete()
        }
    }

    fun discard() {
        val current = staged
        staged = null
        current?.scratch?.delete()
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val scratch = pickerScratch?.let { downloadCacheFile(context.cacheDir, it) }
        val name = pickerName
        pickerScratch = null
        pickerName = null
        if (uri == null) {
            scratch?.delete()
            notice = "已取消保存"
        } else {
            saving = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (scratch == null || !scratch.isFile || name == null) {
                        val removed = withContext(Dispatchers.IO) { deleteIncompleteDocument(context.contentResolver, uri) }
                        notice = if (removed) "下载缓存已失效，请重新下载" else "下载缓存已失效，请检查保存位置是否留下空文件"
                    } else {
                        saveWorkspaceDownload(context.contentResolver, uri, scratch)
                        notice = "已保存：$name"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notice = e.message ?: "保存失败"
                } finally {
                    scratch?.delete()
                    saving = false
                }
            }
        }
    }

    val progressState by progress.collectAsState()
    if (networkJob?.isActive == true) {
        AlertDialog(
            onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("正在下载文件") },
            text = { Column {
                val current = progressState
                Text(if (current == null) "等待服务器响应…" else
                    current.total?.let { "${current.bytes} / $it 字节" } ?: "已下载 ${current.bytes} 字节")
            } },
            confirmButton = { TextButton(onClick = { networkJob?.cancel() }) { Text("取消下载") } },
        )
    }
    staged?.takeUnless { picking }?.let { current ->
        AlertDialog(
            onDismissRequest = { discard() },
            title = { Text("选择保存位置") },
            text = { Text(current.name) },
            confirmButton = {
                TextButton(onClick = {
                    if (pickerScratch == null && staged === current) {
                        pickerScratch = current.scratch.name
                        pickerName = current.name
                        staged = null
                        try {
                            launcher.launch(current.name)
                        } catch (_: Exception) {
                            pickerScratch = null
                            pickerName = null
                            current.scratch.delete()
                            notice = "无法打开系统保存窗口"
                        }
                    }
                }) { Text("保存文件") }
            },
            dismissButton = { TextButton(onClick = { discard() }) { Text("取消") } },
        )
    }
    if (saving) {
        AlertDialog(
            onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("正在保存文件") }, confirmButton = {},
        )
    }

    val enabled = networkJob == null && staged == null && !picking && !saving
    return WorkspaceDownloadControl(enabled, notice) { entry ->
        if (enabled && networkJob == null && staged == null && !entry.isDirectory) {
            notice = null
            progress.value = null
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var temporary: File? = null
                try {
                    // Allocate while this coroutine owns the reference; no IO-to-main ownership handoff.
                    val scratch = File(context.cacheDir, "$DOWNLOAD_CACHE_PREFIX${UUID.randomUUID()}.tmp")
                    temporary = scratch
                    client.downloadWorkspaceFile(projectId, workspaceId, entry.path, scratch) { progress.value = it }
                    ensureActive()
                    staged = StagedDownload(scratch, suggestedDownloadName(entry))
                    temporary = null
                } catch (e: CancellationException) {
                    notice = "已取消下载，未保存文件"
                    throw e
                } catch (e: Exception) {
                    notice = (e as? PiWebException)?.message ?: "无法准备下载"
                } finally {
                    temporary?.delete()
                    networkJob = null
                }
            }
            networkJob = job.takeIf(Job::isActive)
        }
    }
}

private fun deleteIncompleteDocument(resolver: ContentResolver, uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT &&
        runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)

internal suspend fun saveWorkspaceDownload(resolver: ContentResolver, uri: Uri, source: File) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "无法保存到所选位置" }
    var copyFinished = false
    try {
        withContext(Dispatchers.IO) {
            source.inputStream().buffered().use { input ->
                val destination = resolver.openOutputStream(uri, "w") ?: error("无法打开保存位置")
                destination.buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            copyFinished = true
        }
    } catch (e: Exception) {
        // ACTION_CREATE_DOCUMENT creates a new document rather than replacing an existing one.
        val deleted = if (!copyFinished) withContext(NonCancellable + Dispatchers.IO) {
            deleteIncompleteDocument(resolver, uri)
        } else false
        if (e is CancellationException) throw e
        throw IllegalStateException(if (deleted) "保存失败，已清理未完成文件" else "保存失败，请检查保存位置是否留下未完成文件")
    }
}
