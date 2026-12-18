package org.viosonlee.piweb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.FileContent
import org.viosonlee.piweb.api.FileEntry
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.createDirectory
import org.viosonlee.piweb.api.deleteDirectory
import org.viosonlee.piweb.api.deleteFile
import org.viosonlee.piweb.api.fileTree
import org.viosonlee.piweb.api.moveDirectory
import org.viosonlee.piweb.api.moveFile
import org.viosonlee.piweb.api.readFile
import org.viosonlee.piweb.api.writeFile

/** ダイアログの種類。 */
private sealed interface FileDialog {
    data object NewFile : FileDialog
    data object NewFolder : FileDialog
    data class Rename(val entry: FileEntry) : FileDialog
    data class Delete(val entry: FileEntry) : FileDialog
}

@Composable
fun FilesScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var currentPath by remember { mutableStateOf("") }
    val entries = remember { mutableStateListOf<FileEntry>() }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var truncated by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var openFile by remember { mutableStateOf<FileContent?>(null) }
    var openFilePath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(client, workspace.id, currentPath, reloadKey) {
        loading = true
        error = null
        try {
            val tree = client.fileTree(project.id, workspace.id, currentPath)
            entries.clear()
            entries += tree.entries
            truncated = tree.truncated
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    fun runAction(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                reloadKey++
            } catch (e: Exception) {
                error = e.message
            }
        }
    }

    val opened = openFile
    if (opened != null && openFilePath != null) {
        FileEditor(
            client = client,
            project = project,
            workspace = workspace,
            path = openFilePath!!,
            initial = opened,
            onBack = {
                openFile = null
                openFilePath = null
                reloadKey++
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    if (currentPath.isEmpty()) {
                        onBack()
                    } else {
                        currentPath = currentPath.substringBeforeLast('/', "")
                    }
                },
            ) { Text("← 返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text(project.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "/" + currentPath,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            TextButton(onClick = { reloadKey++ }) { Text("刷新") }
        }
        // パンくず
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { currentPath = "" }) { Text("根目录") }
            val segments = currentPath.split('/').filter { it.isNotEmpty() }
            segments.forEachIndexed { index, segment ->
                Text("/", fontSize = 13.sp)
                TextButton(
                    onClick = { currentPath = segments.take(index + 1).joinToString("/") },
                ) { Text(segment) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dialog = FileDialog.NewFile }) { Text("新建文件") }
            Button(onClick = { dialog = FileDialog.NewFolder }) { Text("新建文件夹") }
        }
        error?.let {
            Text("错误：$it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        if (truncated) {
            Text("列表已截断（条数上限）", fontSize = 12.sp)
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            entries.isEmpty() -> Text("空目录。")
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                items(entries) { entry ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (entry.isDirectory) {
                                currentPath = entry.path
                            } else {
                                scope.launch {
                                    try {
                                        openFile = client.readFile(project.id, workspace.id, entry.path)
                                        openFilePath = entry.path
                                    } catch (e: Exception) {
                                        error = e.message
                                    }
                                }
                            }
                        },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                (if (entry.isDirectory) "📁 " else "📄 ") + entry.name,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                listOfNotNull(
                                    entry.size?.let { formatSize(it) },
                                    entry.modifiedAt?.take(16)?.replace('T', ' '),
                                    if (entry.type == "symlink") "symlink" else null,
                                ).joinToString(" · "),
                                fontSize = 12.sp,
                            )
                            Row {
                                TextButton(onClick = { dialog = FileDialog.Rename(entry) }) {
                                    Text("重命名")
                                }
                                TextButton(onClick = { dialog = FileDialog.Delete(entry) }) {
                                    Text("删除")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (val current = dialog) {
        FileDialog.NewFile -> NameDialog(
            title = "新建文件",
            initial = "",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                runAction {
                    client.writeFile(
                        project.id, workspace.id,
                        joinPath(currentPath, name), "",
                        overwrite = false,
                    )
                }
            },
        )
        FileDialog.NewFolder -> NameDialog(
            title = "新建文件夹",
            initial = "",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                runAction {
                    client.createDirectory(project.id, workspace.id, joinPath(currentPath, name))
                }
            },
        )
        is FileDialog.Rename -> NameDialog(
            title = "重命名",
            initial = current.entry.name,
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                val toPath = joinPath(current.entry.path.substringBeforeLast('/', ""), name)
                runAction {
                    if (current.entry.isDirectory) {
                        client.moveDirectory(project.id, workspace.id, current.entry.path, toPath)
                    } else {
                        client.moveFile(project.id, workspace.id, current.entry.path, toPath)
                    }
                }
            },
        )
        is FileDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("确认删除？") },
            text = {
                Text(
                    current.entry.path +
                        if (current.entry.isDirectory) "\n文件夹将连同内容一起删除。" else "",
                )
            },
            confirmButton = {
                Button(onClick = {
                    dialog = null
                    runAction {
                        if (current.entry.isDirectory) {
                            client.deleteDirectory(
                                project.id, workspace.id, current.entry.path,
                                recursive = true,
                            )
                        } else {
                            client.deleteFile(project.id, workspace.id, current.entry.path)
                        }
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) { Text("取消") }
            },
        )
        null -> Unit
    }
}

/** テキストプレビューと編集。画像・バイナリは占位表示のみ。 */
@Composable
private fun FileEditor(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    path: String,
    initial: FileContent,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(initial.content) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedNote by remember { mutableStateOf<String?>(null) }
    val previewOnly = initial.binary || initial.mediaType == "image" || initial.mediaType == "pdf" || initial.truncated

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text(path.substringAfterLast('/'), fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    listOfNotNull(
                        formatSize(initial.size),
                        initial.language,
                        initial.modifiedAt.take(16).replace('T', ' '),
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                )
            }
            if (!previewOnly && !editing) {
                Button(onClick = { editing = true }) { Text("编辑") }
            }
            if (editing) {
                Button(
                    enabled = !saving,
                    onClick = {
                        saving = true
                        error = null
                        scope.launch {
                            try {
                                client.writeFile(project.id, workspace.id, path, text)
                                savedNote = "已保存"
                                editing = false
                            } catch (e: Exception) {
                                error = e.message
                            }
                            saving = false
                        }
                    },
                ) { Text(if (saving) "保存中…" else "保存") }
            }
        }
        error?.let { Text("错误：$it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        savedNote?.let { Text(it, fontSize = 13.sp) }
        if (initial.truncated) {
            Text("内容已截断，为只读模式，禁止编辑保存以防数据丢失。", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        when {
            initial.mediaType == "image" && initial.content.isNotBlank() -> ImagePreview(initial.content)
            initial.mediaType == "pdf" && initial.content.isNotBlank() -> PdfPreview(initial.content)
            previewOnly && !initial.truncated -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("服务端未提供文件字节，暂无法预览（上游 API 限制）")
            }
            editing -> OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            else -> Box(
                modifier = Modifier.fillMaxSize().padding(top = 8.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                Text(
                    text,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称") },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && !name.contains('/'),
                onClick = { onConfirm(name.trim()) },
            ) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun joinPath(dir: String, name: String): String =
    if (dir.isEmpty()) name else "$dir/$name"

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
