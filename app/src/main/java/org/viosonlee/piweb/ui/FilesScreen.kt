package org.viosonlee.piweb.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.workspaceAudioMime
import org.viosonlee.piweb.api.workspaceAudioSource
import org.viosonlee.piweb.api.FileContent
import org.viosonlee.piweb.api.FileEntry
import org.viosonlee.piweb.api.FileTree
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
internal fun FilesScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    initialLocation: RememberedFileLocation? = null,
    onLocationChanged: (RememberedFileLocation) -> Unit = {},
    onBack: () -> Unit,
) {
    // A reused composition must not retain the previous workspace folder or preview.
    key(client, project.id, workspace.id, workspace.path) {
        WorkspaceFilesScreen(client, project, workspace, initialLocation, onLocationChanged, onBack)
    }
}

@Composable
private fun WorkspaceFilesScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    initialLocation: RememberedFileLocation?,
    onLocationChanged: (RememberedFileLocation) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val validatedLocation = remember(initialLocation) { initialLocation?.let { rememberedFileLocation(it.directory, it.preview) } }
    var currentPath by remember { mutableStateOf(validatedLocation?.directory.orEmpty()) }
    var pendingLocation by remember { mutableStateOf(validatedLocation?.takeIf { it.preview != null }) }
    var tree by remember { mutableStateOf<FileTree?>(null) }
    val directoryTree = tree?.takeIf { it.path == currentPath }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var treeError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var openFile by remember { mutableStateOf<FileContent?>(null) }
    var markdownPreview by remember(client, project.id, workspace.id, workspace.path) { mutableStateOf(false) }
    var audioEntry by remember(client, project.id, workspace.id) { mutableStateOf<FileEntry?>(null) }
    var openFilePath by remember { mutableStateOf<String?>(null) }
    val openEpoch = remember { UiRequestEpoch() }
    var openJob by remember(openEpoch) { mutableStateOf<Job?>(null) }

    DisposableEffect(openEpoch) {
        onDispose {
            openEpoch.advance()
            openJob?.cancel()
        }
    }

    fun abandonOpen() {
        pendingLocation = null
        openEpoch.advance()
        openJob?.cancel()
        openJob = null
    }

    fun navigateTo(path: String) {
        // 同じパスを再選択した場合も、直前のファイル選択を取り消す。
        abandonOpen()
        if (currentPath != path) {
            dialog = null
            tree = null
            treeError = null
            currentPath = path
            reloadKey++
            loading = true
        }
        error = null
    }

    fun showFileDialog(next: FileDialog) {
        abandonOpen()
        dialog = next
    }

    fun openWorkspaceFile(path: String, revealUploaded: Boolean = false, restoring: Boolean = false) {
        abandonOpen()
        val token = openEpoch.token()
        error = null
        openJob = scope.launch {
            try {
                val content = client.readFile(project.id, workspace.id, path,
                    requireExactPath = revealUploaded || restoring,
                    exactPreviewError = if (restoring) "无法恢复上次的文件" else "无法打开上传结果")
                if (!openEpoch.current(token)) return@launch
                if (revealUploaded && workspaceAudioMime(path) != null) {
                    audioEntry = FileEntry(path.substringAfterLast('/'), path, "file", content.size, content.modifiedAt)
                } else {
                    openFile = content
                    openFilePath = path
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (openEpoch.current(token)) error = e.message
            } finally {
                if (openEpoch.current(token)) openJob = null
            }
        }
    }

    fun back() {
        when {
            audioEntry != null -> {
                abandonOpen()
                audioEntry = null
            }
            openFile != null -> {
                abandonOpen()
                openFile = null
                openFilePath = null
                reloadKey++
            }
            currentPath.isNotEmpty() -> navigateTo(currentPath.substringBeforeLast('/', ""))
            else -> {
                abandonOpen()
                onBack()
            }
        }
    }

    BackHandler { back() }

    val requestedPath = currentPath
    val requestedReload = reloadKey
    LaunchedEffect(client, project.id, workspace.id, requestedPath, requestedReload) {
        loading = true
        treeError = null
        try {
            val result = client.fileTree(project.id, workspace.id, requestedPath,
                requireExactDirectory = pendingLocation?.directory == requestedPath)
            if (requestedPath == currentPath && requestedReload == reloadKey) {
                if (result.path == requestedPath) tree = result
                else {
                    tree = null
                    treeError = "服务器未返回预期的目录"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (requestedPath == currentPath && requestedReload == reloadKey) {
                tree = null
                treeError = e.message ?: "无法读取目录"
            }
        }
        if (requestedPath == currentPath && requestedReload == reloadKey) loading = false
    }

    LaunchedEffect(pendingLocation, directoryTree, loading, currentPath) {
        val restore = pendingLocation ?: return@LaunchedEffect
        if (loading || restore.directory != currentPath) return@LaunchedEffect
        val listing = directoryTree ?: return@LaunchedEffect
        pendingLocation = null
        val candidate = restore.regularFileForRestore(listing) ?: return@LaunchedEffect
        if (workspaceAudioMime(candidate.path) == null) openWorkspaceFile(candidate.path, restoring = true)
    }

    val confirmedLocation = if (!loading && openJob?.isActive != true && pendingLocation == null && directoryTree != null) {
        rememberedFileLocation(currentPath, openFilePath?.takeIf { opened -> openFile?.path == opened })
    } else null
    androidx.compose.runtime.SideEffect { confirmedLocation?.let(onLocationChanged) }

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

    val download = key(client, project.id, workspace.id) {
        workspaceDownloadControl(client, project.id, workspace.id)
    }
    audioEntry?.let { entry ->
        key(client, project.id, workspace.id, entry.path) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                MobileHeader(entry.name, entry.path, ::back)
                download.notice?.let { Text(it, fontSize = 13.sp) }
                WorkspaceAudioPreview(
                    openPlayer = {
                        val source = client.workspaceAudioSource(project.id, workspace.id, entry.path)
                        try {
                            AndroidAudioPreviewPlayer(source)
                        } catch (e: Exception) {
                            source.close()
                            throw e
                        }
                    },
                    downloadEnabled = download.enabled,
                    onDownload = { download.start(entry) },
                )
            }
        }
        return
    }

    val opened = openFile
    if (opened != null && openFilePath != null) {
        // パスをキーにして編集状態をファイルごとに隔離する。
        key(openFilePath) {
        FileEditor(
            client = client,
            project = project,
            workspace = workspace,
            path = openFilePath!!,
            initial = opened,
            markdownPreview = markdownPreview,
            onMarkdownPreview = { markdownPreview = it },
            onBack = { back() },
        )
        }
        return
    }

    val upload = key(client, project.id, workspace.id, workspace.path) {
        workspaceUploadControl(
            client, project.id, workspace.id, workspace.uploadsFolder, openEpoch,
            onRefresh = { directory -> if (currentPath == directory) reloadKey++ },
            onReveal = { path ->
                navigateTo(path.substringBeforeLast('/', ""))
                openWorkspaceFile(path, revealUploaded = true)
            },
        )
    }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        MobileHeader(project.name, "/$currentPath", ::back) {
            ReloadButton { abandonOpen(); error = null; reloadKey++ }
            MoreActions("新建", onOpen = ::abandonOpen) { close ->
                DropdownMenuItem(text = { Text("新建文件") }, onClick = { close(); showFileDialog(FileDialog.NewFile) })
                DropdownMenuItem(text = { Text("新建文件夹") }, onClick = { close(); showFileDialog(FileDialog.NewFolder) })
                DropdownMenuItem(
                    text = { Text("上传文件") },
                    enabled = upload.enabled,
                    onClick = { close(); abandonOpen(); upload.choose() },
                )
            }
        }
        // パンくず
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { navigateTo("") }) { Text("根目录") }
            val segments = currentPath.split('/').filter { it.isNotEmpty() }
            segments.forEachIndexed { index, segment ->
                Text("/", fontSize = 13.sp)
                TextButton(
                    onClick = { navigateTo(segments.take(index + 1).joinToString("/")) },
                ) { Text(segment) }
            }
        }
        upload.notice?.let { Text(it, fontSize = 13.sp) }
        download.notice?.let { Text(it, fontSize = 13.sp) }
        listOfNotNull(error, treeError).distinct().forEach {
            Text("错误：$it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        if (directoryTree?.truncated == true) {
            Text("列表已截断（条数上限）", fontSize = 12.sp)
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            directoryTree == null -> Unit
            directoryTree.entries.isEmpty() -> Text("空目录。")
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                items(directoryTree.entries) { entry ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (entry.isDirectory) {
                                navigateTo(entry.path)
                            } else if (workspaceAudioMime(entry.path) != null) {
                                abandonOpen()
                                error = null
                                audioEntry = entry
                            } else {
                                openWorkspaceFile(entry.path)
                            }
                        },
                    ) {
                        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                SingleTitle(entry.name)
                                SingleTitle(listOfNotNull(
                                    if (entry.isDirectory) "文件夹" else entry.size?.let { formatSize(it) },
                                    entry.modifiedAt?.take(16)?.replace('T', ' '),
                                    if (entry.type == "symlink") "链接" else null,
                                ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, scroll = false)
                            }
                            MoreActions("文件操作", onOpen = ::abandonOpen) { close ->
                                if (!entry.isDirectory) DropdownMenuItem(
                                    text = { Text("下载到设备") }, enabled = download.enabled,
                                    onClick = { close(); abandonOpen(); download.start(entry) },
                                )
                                DropdownMenuItem(text = { Text("重命名") }, onClick = { close(); showFileDialog(FileDialog.Rename(entry)) })
                                DropdownMenuItem(text = { Text("删除") }, onClick = { close(); showFileDialog(FileDialog.Delete(entry)) })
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

/** テキストプレビューと編集。画像・PDF は file/preview の実バイトで描画する。 */
@Composable
private fun FileEditor(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    path: String,
    initial: FileContent,
    markdownPreview: Boolean,
    onMarkdownPreview: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 編集状態はパスで隔離する。別ファイルへ切り替わっても前の状態を持ち越さない。
    var editing by remember(path) { mutableStateOf(false) }
    var text by remember(path) { mutableStateOf(initial.content) }
    var saving by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var savedNote by remember(path) { mutableStateOf<String?>(null) }
    val previewOnly = initial.binary || initial.mediaType == "image" || initial.mediaType == "pdf" || initial.truncated

    val canPreviewMarkdown = !initial.binary && initial.mediaType == "markdown"

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        MobileHeader(path.substringAfterLast('/'), listOfNotNull(
            formatSize(initial.size), initial.language, initial.modifiedAt.take(16).replace('T', ' '),
        ).joinToString(" · "), onBack) {
            if (!previewOnly && !editing) {
                Button(onClick = { editing = true }) { Text("编辑") }
            }
            if (editing && !previewOnly) {
                Button(
                    enabled = !saving,
                    onClick = {
                        // 保存直前にも読み取り専用条件を再確認する（ボタンの表示制御だけに頼らない）。
                        if (previewOnly || initial.truncated) {
                            error = "该文件为只读（截断/二进制），禁止保存覆盖"
                            editing = false
                            return@Button
                        }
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
        if (!previewOnly && !editing) {
            RawSourceClipboardAction(text, "复制原文", "文件太长，无法一键复制")
        }
        if (canPreviewMarkdown && !editing) {
            TextButton(onClick = { onMarkdownPreview(!markdownPreview) }) {
                Text(if (markdownPreview) "查看 Markdown 原文" else "预览 Markdown")
            }
        }
        when {
            // 画像・PDF の実バイトは file/preview から認証付きで取得する
            // （file JSON の content は空文字）。
            initial.mediaType == "image" ->
                ImagePreview(client, project.id, workspace.id, path)
            initial.mediaType == "pdf" ->
                PdfPreview(client, project.id, workspace.id, path)
            previewOnly && !initial.truncated -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("二进制文件，无法预览")
            }
            editing -> OutlinedTextField(
                value = text,
                enabled = !saving,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            canPreviewMarkdown && markdownPreview -> MarkdownFilePreview(
                text, initial.truncated, Modifier.fillMaxSize().padding(top = 8.dp),
            )
            else -> Box(
                modifier = Modifier.fillMaxSize().padding(top = 8.dp).verticalScroll(rememberScrollState()),
            ) {
                MermaidPreviewPanel(text, filename = path.substringAfterLast('/'), complete = !previewOnly) {
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Text(
                            highlightedSource(text, initial.language, path.substringAfterLast('/'), enabled = !previewOnly),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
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
