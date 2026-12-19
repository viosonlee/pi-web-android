package org.viosonlee.piweb.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.*

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SessionsScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    onBack: () -> Unit,
    onOpenSession: (SessionInfo) -> Unit,
    onUpdates: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(true) }
    var archived by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf(emptyList<SessionInfo>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<SessionInfo?>(null) }
    val snackbar = remember { SnackbarHostState() }

    suspend fun refresh() {
        sessions = client.sessions(workspace.path)
    }

    suspend fun runAction(action: suspend () -> Unit) {
        busy = true
        error = null
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "操作失败，请刷新后重试"
        } finally {
            busy = false
        }
    }

    fun submit(action: suspend () -> Unit) {
        if (busy) return
        menu = null
        scope.launch { runAction(action) }
    }

    LaunchedEffect(client, workspace.path) { runAction { refresh() } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                MobileHeader(project.name, workspace.path, onBack) {
                    ReloadButton(!busy) { submit { refresh() } }
                    MoreActions("工作区选项") { close ->
                        DropdownMenuItem(text = { Text("应用更新") }, onClick = { close(); onUpdates() })
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(onClick = onOpenFiles, modifier = Modifier.weight(1f)) { Text("文件", maxLines = 1) }
                    FilledTonalButton(onClick = onOpenTerminal, modifier = Modifier.weight(1f)) { Text("终端", maxLines = 1) }
                }
                TabRow(selectedTabIndex = if (archived) 1 else 0) {
                    Tab(!archived, onClick = { archived = false; menu = null }, text = { Text("会话") })
                    Tab(archived, onClick = { archived = true; menu = null }, text = { Text("已归档") })
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        floatingActionButton = {
            if (!archived && !busy) ExtendedFloatingActionButton(
                text = { Text("新建会话") }, icon = { Icon(Icons.Rounded.Add, null) },
                onClick = { submit { onOpenSession(client.startSession(workspace.path)) } },
            )
        },
    ) { insets ->
        val visible = sessions.filter { it.archived == archived }
        key(archived) {
            LazyColumn(
                Modifier.fillMaxSize().padding(insets),
                contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) } }
                if (!busy && visible.isEmpty() && error == null) item {
                    Text(if (archived) "暂无已归档会话" else "还没有会话，点下方按钮开始。",
                        modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(visible, key = { it.id }) { session ->
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().combinedClickable(
                                enabled = !busy,
                                onClick = { if (archived) menu = session.id else onOpenSession(session) },
                                onLongClickLabel = "会话操作", onLongClick = { menu = session.id },
                            ).padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SingleTitle(session.title)
                                val date = session.modified.take(16).replace('T', ' ')
                                SingleTitle("${session.messageCount} 条消息" + if (date.isBlank()) "" else " · $date",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    scroll = false)
                            }
                            Box {
                                IconButton(enabled = !busy, onClick = { menu = session.id }) {
                                    Icon(Icons.Rounded.MoreVert, "会话操作")
                                }
                                DropdownMenu(expanded = menu == session.id, onDismissRequest = { menu = null }) {
                                    DropdownMenuItem(text = { Text(if (archived) "恢复会话" else "归档会话") },
                                        onClick = {
                                            submit {
                                                if (session.archived) client.chatRestoreSession(session)
                                                else client.chatArchiveSession(session)
                                                sessions = sessions.map { if (it.id == session.id) it.copy(archived = !it.archived) else it }
                                                scope.launch {
                                                    snackbar.currentSnackbarData?.dismiss()
                                                    snackbar.showSnackbar(if (session.archived) "已恢复到会话列表" else "已归档，可在「已归档」恢复或删除")
                                                }
                                            }
                                        })
                                    if (session.archived) DropdownMenuItem(
                                        text = { Text("永久删除", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { menu = null; toDelete = session },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("永久删除会话？") },
            text = { Column { SingleTitle(target.title); Text("将从服务器删除此会话的记录，无法撤销。") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    submit {
                        client.deleteArchivedSession(target)
                        sessions = sessions.filterNot { it.id == target.id }
                    }
                }) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}
