package org.viosonlee.piweb.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.*

private data class PickedUpload(val uri: Uri, val suggestedName: String, val size: Long?)
private data class UploadReview(val directory: String, val files: List<PickedUpload>)

internal fun workspaceUploadSelection(uris: List<Uri>): List<Uri> =
    uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.distinct()

private fun describePick(resolver: ContentResolver, uri: Uri): PickedUpload {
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
    return PickedUpload(uri, metadata?.first.orEmpty(), metadata?.second)
}

internal data class WorkspaceUploadControl(val enabled: Boolean, val notice: String?, val choose: () -> Unit)

/** Upload streams use only the transient read permission granted by the system picker. */
@Composable
internal fun workspaceUploadControl(
    client: PiWebClient,
    projectId: String,
    workspaceId: String,
    uploadsFolder: String?,
    onRefresh: (String) -> Unit,
): WorkspaceUploadControl {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val refresh by rememberUpdatedState(onRefresh)
    var pickerPending by remember { mutableStateOf(false) }
    var pickerPreference by remember { mutableStateOf<String?>(null) }
    var readingMetadata by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<UploadReview?>(null) }
    var active by remember { mutableStateOf<WorkspaceUploadBatch?>(null) }
    var running by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val pending = pickerPending
        val preference = pickerPreference
        pickerPending = false
        pickerPreference = null
        val files = workspaceUploadSelection(uris)
        if (pending && uris.isNotEmpty()) {
            if (files.isEmpty()) notice = "请选择设备文件"
            else {
                readingMetadata = true
                scope.launch {
                    try {
                        val suggestedDirectory = preference ?: client.gatewayUploadFolder()
                        review = withContext(Dispatchers.IO) {
                            UploadReview(suggestedDirectory, files.map { uri ->
                                currentCoroutineContext().ensureActive()
                                describePick(resolver, uri)
                            })
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        notice = "无法读取所选文件"
                    } finally {
                        readingMetadata = false
                    }
                }
            }
        }
    }

    review?.let { selected ->
        var names by remember(selected) { mutableStateOf(selected.files.map(PickedUpload::suggestedName)) }
        var directory by remember(selected) { mutableStateOf(selected.directory) }
        var createDirs by remember(selected) { mutableStateOf(true) }
        val destination = runCatching {
            normalizeUploadReviewDirectory(directory).also { uploadBatchDestinations(it, names) }
        }
        val destinationError = destination.exceptionOrNull()
        val confirmedDirectory = destination.getOrNull()
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text("确认上传 ${selected.files.size} 个文件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyColumn(Modifier.heightIn(max = 288.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            OutlinedTextField(
                                value = directory,
                                onValueChange = { directory = it },
                                label = { Text("目标目录") },
                                supportingText = {
                                    val actual = confirmedDirectory?.let {
                                        if (it.isEmpty()) "工作区根目录" else it
                                    }
                                    Text(actual?.let { "实际目录：$it；不覆盖同名文件" }
                                        ?: "工作区相对路径，留空为根目录；不覆盖同名文件")
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().toggleable(
                                    value = createDirs, role = Role.Checkbox, onValueChange = { createDirs = it },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = createDirs, onCheckedChange = null)
                                Text("创建缺少的目录")
                            }
                        }
                        itemsIndexed(selected.files) { i, file ->
                            OutlinedTextField(
                                value = names[i],
                                onValueChange = { name -> names = names.toMutableList().also { it[i] = name } },
                                label = { Text("文件 ${i + 1} 名称") },
                                supportingText = { if (file.size != null) Text("${file.size} 字节") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    destinationError?.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(enabled = confirmedDirectory != null, onClick = {
                    if (active == null && confirmedDirectory != null) {
                        val batch = WorkspaceUploadBatch(client, projectId, workspaceId, confirmedDirectory,
                            selected.files.mapIndexed { i, file ->
                                WorkspaceUploadSource(names[i].trim(), file.size) {
                                    resolver.openInputStream(file.uri) ?: throw java.io.IOException("无法打开所选文件")
                                }
                            }, createDirs = createDirs)
                        review = null
                        notice = null
                        active = batch
                        running = true
                        cancelling = false
                        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                batch.run()
                            } finally {
                                running = false
                                transferJob = null
                                if (scope.isActive) refresh(confirmedDirectory)
                            }
                        }
                        transferJob = job.takeIf { it.isActive }
                    }
                }) { Text("上传") }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("取消") } },
        )
    }
    active?.let { batch ->
        val rows by batch.rows.collectAsState()
        fun closeResults() {
            notice = "已保存 ${rows.count { it.state == WorkspaceUploadState.SAVED }} / ${rows.size} 个文件"
            active = null
        }
        AlertDialog(
            onDismissRequest = { if (!running) closeResults() },
            properties = DialogProperties(dismissOnBackPress = !running, dismissOnClickOutside = !running),
            title = { Text(if (running) "正在上传" else "上传结果") },
            text = {
                LazyColumn(Modifier.height(216.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(rows) { _, row ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(row.name)
                            val progress = row.progress
                            Text(when (row.state) {
                                WorkspaceUploadState.QUEUED -> "等待上传"
                                WorkspaceUploadState.SENDING -> {
                                    val total = progress.totalBytes
                                    when {
                                        total != null && progress.sentBytes >= total -> "等待服务器确认…"
                                        total != null -> "${progress.sentBytes} / $total 字节"
                                        else -> "已发送 ${progress.sentBytes} 字节"
                                    }
                                }
                                WorkspaceUploadState.SAVED -> "已保存"
                                WorkspaceUploadState.REJECTED -> "未保存：${row.detail.orEmpty()}"
                                WorkspaceUploadState.UNCONFIRMED -> "未确认保存：${row.detail.orEmpty()}"
                                WorkspaceUploadState.NOT_STARTED -> "未开始"
                            })
                            if (row.state == WorkspaceUploadState.SENDING) {
                                val fraction = progress.fraction
                                if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (running) TextButton(enabled = !cancelling, onClick = {
                    cancelling = true
                    transferJob?.cancel()
                }) { Text("取消上传") }
                else TextButton(onClick = ::closeResults) { Text("完成") }
            },
        )
    }

    val canChoose = !pickerPending && !readingMetadata && review == null && active == null
    val pickerNotice = if (readingMetadata) "正在读取上传设置和所选文件…" else notice
    return WorkspaceUploadControl(canChoose, pickerNotice) {
        if (canChoose) {
            notice = null
            pickerPreference = uploadsFolder
            pickerPending = true
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                pickerPending = false
                pickerPreference = null
                notice = "无法打开系统文件选择器"
            }
        }
    }
}
