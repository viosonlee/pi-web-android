package org.viosonlee.piweb.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.WorkspaceUploadProgress
import org.viosonlee.piweb.api.uploadDestination
import org.viosonlee.piweb.api.uploadWorkspaceFile

private data class PickedUpload(
    val uri: Uri,
    val directory: String,
    val suggestedName: String,
    val size: Long?,
)

private fun describePick(resolver: ContentResolver, uri: Uri, directory: String): PickedUpload {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "请选择设备文件" }
    val metadata = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) cursor.getString(nameIndex).orEmpty() else ""
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex).takeIf { it >= 0 }
                } else null
                name to size
            }
    }.getOrNull()
    return PickedUpload(uri, directory, metadata?.first.orEmpty(), metadata?.second)
}

private data class UploadAttempt(
    val fileName: String,
    val progress: MutableStateFlow<WorkspaceUploadProgress>,
)

internal data class WorkspaceUploadControl(
    val enabled: Boolean,
    val notice: String?,
    val choose: (String) -> Unit,
)

/** 選ばれた content URI の一時権限だけ使い、保持・共有しない。 */
@Composable
internal fun workspaceUploadControl(
    client: PiWebClient,
    projectId: String,
    workspaceId: String,
    onRefresh: () -> Unit,
): WorkspaceUploadControl {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val refresh by rememberUpdatedState(onRefresh)
    var pickerDirectory by remember(client, projectId, workspaceId) { mutableStateOf<String?>(null) }
    var readingMetadata by remember(client, projectId, workspaceId) { mutableStateOf(false) }
    var picked by remember(client, projectId, workspaceId) { mutableStateOf<PickedUpload?>(null) }
    var active by remember(client, projectId, workspaceId) { mutableStateOf<UploadAttempt?>(null) }
    var transferJob by remember(client, projectId, workspaceId) { mutableStateOf<Job?>(null) }
    var notice by remember(client, projectId, workspaceId) { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val directory = pickerDirectory
        pickerDirectory = null
        if (uri != null && directory != null) {
            readingMetadata = true
            scope.launch {
                try {
                    picked = withContext(Dispatchers.IO) { describePick(resolver, uri, directory) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notice = e.message ?: "无法读取所选文件"
                } finally {
                    readingMetadata = false
                }
            }
        }
    }

    picked?.let { selected ->
        var name by remember(selected) { mutableStateOf(selected.suggestedName) }
        val destinationError = runCatching { uploadDestination(selected.directory, name) }.exceptionOrNull()
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("上传文件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("目标目录：/${selected.directory}（不覆盖同名文件）")
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("文件名") },
                        singleLine = true,
                        isError = destinationError != null && name.isNotBlank(),
                    )
                    destinationError?.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    enabled = destinationError == null,
                    onClick = {
                        if (active == null) {
                            val fileName = name.trim()
                            val attempt = UploadAttempt(
                                fileName, MutableStateFlow(WorkspaceUploadProgress(0, selected.size)),
                            )
                            picked = null
                            notice = null
                            active = attempt
                            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    val saved = client.uploadWorkspaceFile(
                                        projectId = projectId,
                                        workspaceId = workspaceId,
                                        directory = selected.directory,
                                        fileName = fileName,
                                        size = selected.size,
                                        open = { resolver.openInputStream(selected.uri) ?: error("无法打开所选文件") },
                                        onProgress = { attempt.progress.value = it },
                                    )
                                    notice = "已上传：$saved"
                                } catch (e: CancellationException) {
                                    notice = "已取消上传请求。如果服务器已保存，文件仍会出现在列表中。"
                                    throw e
                                } catch (e: Exception) {
                                    notice = e.message ?: "上传失败"
                                } finally {
                                    active = null
                                    transferJob = null
                                    refresh()
                                }
                            }
                            transferJob = job.takeIf { it.isActive }
                        }
                    },
                ) { Text("上传") }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text("取消") } },
        )
    }
    active?.let { attempt ->
        val progress by attempt.progress.collectAsState()
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("正在上传") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(attempt.fileName)
                    val fraction = progress.fraction
                    if (fraction == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    val total = progress.totalBytes
                    Text(
                        when {
                            total != null && progress.sentBytes >= total -> "等待服务器确认…"
                            total != null -> "${progress.sentBytes} / $total 字节"
                            else -> "已发送 ${progress.sentBytes} 字节"
                        },
                    )
                }
            },
            confirmButton = { TextButton(onClick = { transferJob?.cancel() }) { Text("取消上传") } },
        )
    }

    val canChoose = pickerDirectory == null && !readingMetadata && picked == null && active == null
    return WorkspaceUploadControl(canChoose, notice) { directory ->
        if (canChoose) {
            notice = null
            pickerDirectory = directory
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                pickerDirectory = null
                notice = "无法打开系统文件选择器"
            }
        }
    }
}
