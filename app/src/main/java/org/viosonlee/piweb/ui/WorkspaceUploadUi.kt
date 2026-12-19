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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
private data class UploadReview(val directory: String, val files: List<PickedUpload>, val navigationToken: Long)
private data class ActiveUpload(val batch: WorkspaceUploadBatch, val navigationToken: Long)
private data class OverwriteUploadReview(val directory: String, val count: Int, val upload: ActiveUpload)

private fun uploadDirectoryLabel(directory: String): String =
    if (directory.isEmpty()) "工作区根目录（/）" else "相对路径：$directory"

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
    navigationEpoch: UiRequestEpoch,
    onRefresh: (String) -> Unit,
    onReveal: (String) -> Unit,
): WorkspaceUploadControl {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val refresh by rememberUpdatedState(onRefresh)
    val reveal by rememberUpdatedState(onReveal)
    var pickerToken by remember { mutableStateOf<Long?>(null) }
    var pickerPreference by remember { mutableStateOf<String?>(null) }
    var readingMetadata by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<UploadReview?>(null) }
    var overwriteReview by remember { mutableStateOf<OverwriteUploadReview?>(null) }
    var active by remember { mutableStateOf<ActiveUpload?>(null) }
    var running by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val navigationToken = pickerToken
        val preference = pickerPreference
        pickerToken = null
        pickerPreference = null
        val files = workspaceUploadSelection(uris)
        if (navigationToken != null && uris.isNotEmpty()) {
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
                            }, navigationToken)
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

    fun startBatch(upload: ActiveUpload, directory: String) {
        if (active != null || !scope.isActive) return
        review = null
        overwriteReview = null
        notice = null
        active = upload
        running = true
        cancelling = false
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                upload.batch.run()
            } finally {
                running = false
                transferJob = null
                if (scope.isActive && navigationEpoch.current(upload.navigationToken)) refresh(directory)
            }
        }
        transferJob = job.takeIf { it.isActive }
    }

    review?.let { selected ->
        var names by remember(selected) { mutableStateOf(selected.files.map(PickedUpload::suggestedName)) }
        var directory by remember(selected) { mutableStateOf(selected.directory) }
        var createDirs by remember(selected) { mutableStateOf(true) }
        var overwrite by remember(selected) { mutableStateOf(false) }
        val destination = runCatching {
            normalizeUploadReviewDirectory(directory).also { uploadBatchDestinations(it, names) }
        }
        val destinationError = destination.exceptionOrNull()
        val confirmedDirectory = destination.getOrNull()
        if (overwriteReview == null) AlertDialog(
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
                                    val actual = confirmedDirectory?.let(::uploadDirectoryLabel)
                                    val mode = if (overwrite) "覆盖同名文件需再次确认" else "不覆盖同名文件"
                                    Text(actual?.let { "实际目录：$it；$mode" }
                                        ?: "工作区相对路径，留空为根目录；$mode")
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
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                    value = overwrite, role = Role.Checkbox, onValueChange = { overwrite = it },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = overwrite, onCheckedChange = null)
                                Text("允许覆盖本批同名文件")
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
                    if (review === selected && active == null && overwriteReview == null &&
                        confirmedDirectory != null && scope.isActive) {
                        val batch = WorkspaceUploadBatch(client, projectId, workspaceId, confirmedDirectory,
                            selected.files.mapIndexed { i, file ->
                                WorkspaceUploadSource(names[i].trim(), file.size) {
                                    resolver.openInputStream(file.uri) ?: throw java.io.IOException("无法打开所选文件")
                                }
                            }, createDirs = createDirs, overwrite = overwrite)
                        val upload = ActiveUpload(batch, selected.navigationToken)
                        if (overwrite) overwriteReview = OverwriteUploadReview(confirmedDirectory, selected.files.size, upload)
                        else startBatch(upload, confirmedDirectory)
                    }
                }) { Text(if (overwrite) "下一步" else "上传") }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("取消") } },
        )
    }
    overwriteReview?.let { pending ->
        fun returnToReview() {
            if (overwriteReview === pending) overwriteReview = null
        }
        AlertDialog(
            onDismissRequest = ::returnToReview,
            title = { Text("确认允许覆盖") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("工作区内的目标目录：${uploadDirectoryLabel(pending.directory)}")
                    Text("本批 ${pending.count} 个文件；同名文件可能被替换。")
                    Text("如果同名项是符号链接，可能覆盖同一工作区内其他目录中的文件。")
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (overwriteReview === pending) startBatch(pending.upload, pending.directory)
                }) { Text("确认并上传") }
            },
            dismissButton = { TextButton(onClick = ::returnToReview) { Text("返回检查") } },
        )
    }
    active?.let { upload ->
        val rows by upload.batch.rows.collectAsState()
        val firstSavedPath = rows.firstNotNullOfOrNull { row -> row.savedPath }
        val showReveal = !running && firstSavedPath != null && navigationEpoch.current(upload.navigationToken)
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
                else if (showReveal && firstSavedPath != null) {
                    TextButton(onClick = {
                        if (!running && active === upload && scope.isActive &&
                            navigationEpoch.current(upload.navigationToken)) {
                            closeResults()
                            reveal(firstSavedPath)
                        }
                    }) { Text("查看首个已保存文件") }
                } else TextButton(onClick = ::closeResults) { Text("完成") }
            },
            dismissButton = {
                if (showReveal) TextButton(onClick = ::closeResults) { Text("完成") }
            },
        )
    }

    val canChoose = pickerToken == null && !readingMetadata && review == null && overwriteReview == null && active == null
    val pickerNotice = if (readingMetadata) "正在读取上传设置和所选文件…" else notice
    return WorkspaceUploadControl(canChoose, pickerNotice) {
        if (canChoose) {
            notice = null
            pickerPreference = uploadsFolder
            pickerToken = navigationEpoch.token()
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                pickerToken = null
                pickerPreference = null
                notice = "无法打开系统文件选择器"
            }
        }
    }
}
