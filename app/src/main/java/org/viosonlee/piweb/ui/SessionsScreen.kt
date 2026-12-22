package org.viosonlee.piweb.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.*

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
    onOpenGit: (() -> Unit)? = null,
    onOpenScheduledConversation: ((ResolvedScheduledConversation) -> Unit)? = null,
) {
    if (!workspace.canOpenScopedWorkspace(project)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            MobileHeader("工作区", back = onBack)
            Text("此工作区的身份或路径未核实，无法打开。")
        }
        return
    }
    key(client, project.id, workspace.id, workspace.path, workspace.routeIdentityVerified) {
        var panel by remember { mutableStateOf<String?>(null) }
        var linkedRelay by remember { mutableStateOf<RelaySessionIdentity?>(null) }
        var section by remember { mutableStateOf(CatalogSection.CURRENT) }
        when (panel) {
            "relays" -> WorkspaceRelaysPanel(client, project, workspace, linkedRelay, { linkedRelay = null }) {
                panel = null
                linkedRelay = null
            }
            "tasks" -> WorkspaceTasksPanel(client, workspace) { panel = null }
            "scheduled" -> SchedulePanel(client, workspace, onOpenScheduledConversation) { panel = null }
            "info" -> WorkspaceInfoPanel(project, workspace) { panel = null }
            else -> ScopedSessionsScreen(client, project, workspace, onBack, onOpenSession, onUpdates,
                onOpenFiles, onOpenTerminal, onOpenGit, section, { section = it }, { relay ->
                    linkedRelay = relay
                    panel = "relays"
                }) { panel = it }
        }
    }
}

private data class CatalogRename(val row: CatalogSession, val text: String, val error: String? = null)

private suspend fun <T> catalogOptional(action: suspend () -> T): T? = try {
    action()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScopedSessionsScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    onBack: () -> Unit,
    onOpenSession: (SessionInfo) -> Unit,
    onUpdates: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenGit: (() -> Unit)?,
    section: CatalogSection,
    onSection: (CatalogSection) -> Unit,
    onLinkedRelay: (RelaySessionIdentity) -> Unit,
    panel: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var rows by remember { mutableStateOf(emptyList<CatalogSession>()) }
    var relaysEnabled by remember { mutableStateOf(false) }
    var relayProbe by remember { mutableStateOf<Any?>(null) }
    var pins by remember { mutableStateOf<CatalogPins?>(null) }
    var unread by remember { mutableStateOf<CatalogUnread?>(null) }
    var selection by remember { mutableStateOf<CatalogSelection?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<CatalogSessionKey?>(null) }
    var tree by remember { mutableStateOf<CatalogSession?>(null) }
    var toDelete by remember { mutableStateOf<List<CatalogSession>>(emptyList()) }
    var rename by remember { mutableStateOf<CatalogRename?>(null) }
    var expandedGroups by remember { mutableStateOf<Set<CatalogSessionKey>>(emptySet()) }
    val snackbar = remember { SnackbarHostState() }

    fun installRows(next: List<CatalogSession>) {
        rows = next
        selection = selection?.reconcile(next)
    }

    suspend fun refresh() = coroutineScope {
        val nextPins = async { catalogOptional { client.sessionCatalogPins(project.id, workspace.id) } }
        val nextUnread = async { catalogOptional { client.sessionUnreadCatalog() } }
        relaysEnabled = false
        relayProbe = null
        val nextRows = client.sessionCatalog(workspace.path)
        installRows(nextRows)
        if (nextRows.any { it.relay != null && it.info.cwd == workspace.path }) relayProbe = Any()
        pins = nextPins.await()
        unread = nextUnread.await()
    }

    LaunchedEffect(relayProbe) {
        val probe = relayProbe ?: return@LaunchedEffect
        val enabled = catalogOptional { client.workspaceRelays(project.id, workspace.id) } != null
        if (relayProbe === probe) relaysEnabled = enabled
    }

    suspend fun runAction(action: suspend () -> Unit) {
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

    fun startRefresh() {
        if (busy || refreshing) return
        refreshing = true
        error = null
        // Enter try/finally immediately, even if a mutation cancels this job in the same UI turn.
        refreshJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "列表刷新失败，请重试"
            } finally {
                refreshing = false
                refreshJob = null
            }
        }
    }

    fun submit(action: suspend () -> Unit) {
        if (busy) return
        // A background read must not race a mutation and reinstall its older snapshot.
        refreshJob?.cancel()
        busy = true
        menu = null
        scope.launch { runAction(action) }
    }

    fun say(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    fun leave() {
        if (busy) return
        if (selection != null) selection = null else {
            refreshJob?.cancel()
            onBack()
        }
    }

    val lifecycleOwner = LocalView.current.findViewTreeLifecycleOwner()
    val latestStartRefresh by rememberUpdatedState(::startRefresh)
    LaunchedEffect(lifecycleOwner) {
        val lifecycle = lifecycleOwner?.lifecycle
        if (lifecycle == null) {
            latestStartRefresh()
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (true) {
                    latestStartRefresh()
                    kotlinx.coroutines.delay(15_000)
                }
            } finally {
                // Finish cancellation before repeatOnLifecycle starts a new foreground refresh.
                withContext(NonCancellable) { refreshJob?.cancelAndJoin() }
            }
        }
    }
    BackHandler(enabled = selection != null || busy || refreshing) { leave() }

    suspend fun executeBatch(action: CatalogBulkAction, targets: List<CatalogSession>) {
        val available = rows.associateBy(CatalogSession::key)
        check(targets.isNotEmpty() && targets.all {
            val row = available[it.key]
            row != null && if (action == CatalogBulkAction.ARCHIVE) row.canArchive else row.info.archived
        }) { "会话状态已更改，请重新选择" }
        val response = client.mutateSessionCatalog(action, targets.map(CatalogSession::key))
        val outcome = catalogBatchOutcome(targets, response)
        val confirmed = outcome.succeeded.mapTo(hashSetOf(), CatalogSession::key)
        // 更新已获得服务端明确确认的条目，然后重新读取服务端权威状态。
        installRows(rows.mapNotNull { row ->
            if (row.key !in confirmed) row
            else if (action == CatalogBulkAction.ARCHIVE) row.copy(info = row.info.copy(archived = true))
            else null
        })
        val refreshed = catalogOptional { refresh(); true } == true
        val verb = if (action == CatalogBulkAction.ARCHIVE) "归档" else "删除"
        if (outcome.unsuccessful.isNotEmpty()) {
            val details = response.failures.take(3).joinToString("\n") { f ->
                val title = targets.firstOrNull { it.info.id == f.sessionId }?.info?.title ?: f.sessionId
                "$title：${f.error}"
            }
            error = "已$verb ${outcome.succeeded.size} 项；${outcome.unsuccessful.size} 项未确认。"
                .plus(if (details.isNotBlank()) "\n$details" else "")
                .plus(if (!refreshed) "\n列表刷新失败，请手动刷新。" else "")
        } else if (!refreshed) {
            error = "服务器已确认$verb，但列表刷新失败。"
        } else {
            say("已$verb ${outcome.succeeded.size} 个会话")
        }
    }

    suspend fun changePin(row: CatalogSession, current: CatalogPins) {
        try {
            pins = client.saveSessionCatalogPins(project.id, workspace.id, current.toggle(row.info.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pins = catalogOptional { client.sessionCatalogPins(project.id, workspace.id) }
            if (e.message?.startsWith("HTTP 409:") == true) error = "其他客户端已更新置顶列表，请确认后重试。"
            else throw e
        }
    }

    suspend fun movePin(row: CatalogSession, direction: Int, current: CatalogPins) {
        try {
            pins = client.saveSessionCatalogPins(project.id, workspace.id, current.move(row.info.id, direction))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pins = catalogOptional { client.sessionCatalogPins(project.id, workspace.id) }
            if (e.message?.startsWith("HTTP 409:") == true) error = "其他客户端已更新置顶顺序，请确认后重试。"
            else throw e
        }
    }

    suspend fun markRead(targets: List<CatalogSession>, observed: CatalogUnread) {
        var failures = 0
        for (row in targets) {
            try {
                client.acknowledgeCatalogSession(row.key, observed)?.let { unread = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failures++
            }
        }
        if (failures > 0) error = "$failures 个会话未能标为已读，请刷新后重试。"
    }

    val orderedRows = orderCatalogRows(rows.filter { it.info.archived == section.archived }, pins)
    val groupCounts = agentChildCounts(orderedRows)
    val parentTitles = agentParentTitles(orderedRows)
    val visible = visibleCatalogRows(orderedRows, expandedGroups)
    var query by remember(section) { mutableStateOf("") }
    val normalizedQuery = query.trim().lowercase()
    val searchableRows = if (normalizedQuery.isBlank()) visible else visibleCatalogRows(orderedRows, groupCounts.keys)
    val filteredVisible = if (normalizedQuery.isBlank()) visible else searchableRows.filter { row ->
        listOfNotNull(row.info.title, row.info.name, row.info.cwd, parentTitles[row.key])
            .any { it.lowercase().contains(normalizedQuery) }
    }
    val observedUnread = unread
    val visibleUnreadCount = if (section.archived) 0 else visible.count { it.key in observedUnread?.completionOrders.orEmpty() }
    val currentSelection = selection
    val chosenRows = currentSelection?.selectedRows(rows).orEmpty()
    val archiveTargets = currentSelection?.targets(CatalogBulkAction.ARCHIVE, rows).orEmpty()
    val deleteTargets = currentSelection?.targets(CatalogBulkAction.DELETE_ARCHIVED, rows).orEmpty()
    val readTargets = chosenRows.filter { !it.info.archived && it.key in observedUnread?.completionOrders.orEmpty() }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                MobileHeader(project.name, workspace.path, { leave() }) {
                    ReloadButton(!busy && !refreshing) { startRefresh() }
                }
                Text("会话目录", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 8.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).then(
                            if (rename != null) Modifier.clearAndSetSemantics {} else Modifier
                        ), singleLine = true,
                        placeholder = { Text("搜索会话") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = if (query.isNotEmpty()) ({
                            IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除搜索") }
                        }) else null,
                    )
                    MoreActions("工作区选项", enabled = !busy) { close ->
                        DropdownMenuItem(text = { Text("工作区信息") }, onClick = { close(); panel("info") })
                        DropdownMenuItem(text = { Text("工作区任务") }, onClick = { close(); panel("tasks") })
                        DropdownMenuItem(text = { Text("定时任务") }, onClick = { close(); panel("scheduled") })
                        DropdownMenuItem(text = { Text("交接文档（Relays）") }, onClick = { close(); panel("relays") })
                        DropdownMenuItem(text = { Text("应用更新") }, onClick = { close(); onUpdates() })
                    }
                }
                TabRow(selectedTabIndex = section.ordinal) {
                    CatalogSection.entries.forEach { tab ->
                        Tab(selected = section == tab, enabled = !busy, onClick = {
                            if (section != tab) {
                                onSection(tab); menu = null; selection = null; expandedGroups = emptySet(); query = ""
                            }
                        }, text = {
                            Text(if (tab.archived) "已归档" else if (visibleUnreadCount > 0) "会话 · 未读 $visibleUnreadCount" else "会话")
                        })
                    }
                }
                if (visible.isNotEmpty() || currentSelection != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = !busy, onClick = {
                            menu = null
                            selection = if (currentSelection == null) CatalogSelection(section) else null
                        }) { Text(if (currentSelection == null) "批量选择" else "退出选择") }
                        if (currentSelection != null) TextButton(enabled = !busy, onClick = {
                            selection = if (chosenRows.isEmpty()) currentSelection.selectAll(filteredVisible)
                            else currentSelection.copy(keys = emptySet())
                        }) { Text(if (chosenRows.isEmpty()) "全选" else "清空（${chosenRows.size}）") }
                    }
                    if (currentSelection != null) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (section.archived) OutlinedButton(enabled = !busy && deleteTargets.isNotEmpty(),
                            onClick = { toDelete = deleteTargets }) { Text("永久删除（${deleteTargets.size}）") }
                        else {
                            OutlinedButton(enabled = !busy && archiveTargets.isNotEmpty(),
                                onClick = { submit { executeBatch(CatalogBulkAction.ARCHIVE, archiveTargets) } }) { Text("归档（${archiveTargets.size}）") }
                            if (observedUnread != null) OutlinedButton(enabled = !busy && readTargets.isNotEmpty(),
                                onClick = { submit { markRead(readTargets, observedUnread) } }) { Text("标为已读") }
                        }
                    }
                }
                if (busy || refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = {
            Column {
                if (!section.archived && !busy && currentSelection == null) {
                    Button(onClick = { submit { onOpenSession(client.startSession(workspace.path)) } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 52.dp)) {
                        Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("新建会话")
                    }
                }
                NavigationBar(windowInsets = WindowInsets.navigationBars) {
                    NavigationBarItem(selected = false, enabled = !busy, onClick = onOpenFiles,
                        icon = { Text("文件", style = MaterialTheme.typography.labelSmall) }, label = { Text("文件") })
                    NavigationBarItem(selected = false, enabled = !busy, onClick = onOpenTerminal,
                        icon = { Text("终端", style = MaterialTheme.typography.labelSmall) }, label = { Text("终端") })
                    if (onOpenGit != null) NavigationBarItem(selected = false, enabled = !busy, onClick = onOpenGit,
                        icon = { Text("Git", style = MaterialTheme.typography.labelSmall) }, label = { Text("Git") })
                    NavigationBarItem(selected = true, enabled = true, onClick = {},
                        icon = { Icon(Icons.Rounded.Notifications, "会话导航") }, label = null)
                }
            }
        },
    ) { insets ->
        key(section) {
            LazyColumn(
                Modifier.fillMaxSize().padding(insets),
                contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) } }
                if (!busy && !refreshing && filteredVisible.isEmpty() && error == null) item {
                    Text(if (normalizedQuery.isNotBlank()) "没有匹配的会话" else if (section.archived) "暂无已归档会话" else "还没有会话，点下方按钮开始。",
                        modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(filteredVisible, key = { "${it.key.cwd}\u0000${it.key.id}" }) { row ->
                    val session = row.info
                    val selected = row.key in currentSelection?.keys.orEmpty()
                    val isPinned = row.canPin && session.id in pins?.ids.orEmpty()
                    val isUnread = !session.archived && row.key in observedUnread?.completionOrders.orEmpty()
                    Surface(shape = MaterialTheme.shapes.medium, color = if (selected)
                        MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().combinedClickable(
                                enabled = !busy,
                                onClick = {
                                    if (currentSelection != null) selection = currentSelection.toggle(row)
                                    else if (session.archived) menu = row.key
                                    else onOpenSession(session)
                                },
                                onLongClickLabel = "会话操作",
                                onLongClick = { if (currentSelection == null) menu = row.key },
                            ).padding(
                                start = if (row.agentSubsession) 28.dp else 12.dp,
                                end = 4.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (currentSelection != null) Checkbox(checked = selected, onCheckedChange = null,
                                modifier = Modifier.padding(end = 12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        if (row.agentSubsession) "子会话 · ${parentTitles[row.key] ?: "所属主会话"}" else "主会话",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (row.agentSubsession) MaterialTheme.colorScheme.tertiary
                                            else MaterialTheme.colorScheme.primary,
                                    )
                                    SingleTitle(session.title, Modifier.weight(1f))
                                }
                                val details = listOfNotNull(
                                    "置顶".takeIf { isPinned }, "未读".takeIf { isUnread },
                                    "${session.messageCount} 条消息",
                                    session.modified.take(16).replace('T', ' ').takeIf(String::isNotBlank),
                                ).joinToString(" · ")
                                SingleTitle(details, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, scroll = false)
                                groupCounts[row.key]?.let { count ->
                                    TextButton(
                                        onClick = {
                                            expandedGroups = if (row.key in expandedGroups) expandedGroups - row.key
                                            else expandedGroups + row.key
                                        },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                        modifier = Modifier.semantics {
                                            contentDescription = if (row.key in expandedGroups) "收起子会话" else "展开子会话"
                                        },
                                    ) { Text(if (row.key in expandedGroups) "收起子会话（$count）" else "子会话（$count）") }
                                }
                                val relay = row.relay
                                if (relaysEnabled && relay != null && session.cwd == workspace.path && currentSelection == null) {
                                    TextButton(enabled = !busy, onClick = { onLinkedRelay(relay) }) {
                                        SingleTitle("交接包：${relay.relayName} · ${relay.leg}", scroll = false)
                                    }
                                }
                            }
                            if (currentSelection == null) Box {
                                IconButton(enabled = !busy, onClick = { menu = row.key }) {
                                    Icon(Icons.Rounded.MoreVert, "会话操作")
                                }
                                DropdownMenu(expanded = menu == row.key && !busy, onDismissRequest = { menu = null }) {
                                    if (session.archived) {
                                        DropdownMenuItem(text = { Text("只读查看") }, onClick = {
                                            menu = null
                                            onOpenSession(session)
                                        })
                                        DropdownMenuItem(text = { Text("恢复会话") }, onClick = {
                                            submit {
                                                client.chatRestoreSession(session)
                                                installRows(rows.map {
                                                    if (it.key == row.key) it.copy(info = it.info.copy(archived = false)) else it
                                                })
                                                refresh()
                                                say("已恢复到会话列表")
                                            }
                                        })
                                        DropdownMenuItem(text = { Text("永久删除", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = { menu = null; toDelete = listOf(row) })
                                    } else {
                                        if (row.persisted) DropdownMenuItem(text = { Text("重命名") }, onClick = {
                                            menu = null
                                            rename = CatalogRename(row, session.name.orEmpty())
                                        })
                                        pins?.takeIf { row.canPin }?.let { snapshot ->
                                            DropdownMenuItem(text = { Text(if (isPinned) "取消置顶" else "置顶") },
                                                onClick = { submit { changePin(row, snapshot) } })
                                            if (isPinned) {
                                                val pinIndex = snapshot.ids.indexOf(session.id)
                                                DropdownMenuItem(
                                                    text = { Text("置顶上移") },
                                                    enabled = pinIndex > 0,
                                                    onClick = { submit { movePin(row, -1, snapshot) } },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("置顶下移") },
                                                    enabled = pinIndex >= 0 && pinIndex < snapshot.ids.lastIndex,
                                                    onClick = { submit { movePin(row, 1, snapshot) } },
                                                )
                                            }
                                        }
                                        if (observedUnread != null && (isUnread || row.canMarkUnread)) DropdownMenuItem(
                                            text = { Text(if (isUnread) "标为已读" else "标为未读") }, onClick = {
                                                submit {
                                                    if (isUnread) markRead(listOf(row), observedUnread)
                                                    else unread = client.markCatalogSessionUnread(row.key)
                                                }
                                            })
                                        if (row.canArchive) DropdownMenuItem(text = { Text("连同子会话归档") }, onClick = {
                                            menu = null
                                            tree = row
                                        })
                                        if (row.canArchive) DropdownMenuItem(text = { Text("归档会话") }, onClick = {
                                            submit { executeBatch(CatalogBulkAction.ARCHIVE, listOf(row)) }
                                        })
                                    }
                                    val link = if (menu == row.key && !busy) client.sessionBrowserLink(row) else null
                                    if (link != null) DropdownMenuItem(text = { Text("复制会话链接") }, onClick = {
                                        if (menu == row.key && !busy &&
                                            rows.any { it.key == row.key && client.sessionBrowserLink(it) == link }
                                        ) {
                                            menu = null
                                            val copied = runCatching {
                                                val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                                val clip = ClipData.newPlainText("PI WEB 会话链接", link)
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                    clip.description.extras = PersistableBundle().apply {
                                                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                                    }
                                                }
                                                clipboard.setPrimaryClip(clip)
                                            }.isSuccess
                                            say(if (copied) "已复制会话链接" else "无法访问剪贴板")
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    tree?.let { target ->
        AlertDialog(onDismissRequest = { tree = null }, title = { Text("连同子会话归档？") },
            text = { Text("${target.info.title}\n${target.info.cwd}\n此操作将归档该会话及其所有后代。") },
            confirmButton = { TextButton(onClick = {
                tree = null
                submit {
                    check(rows.singleOrNull { it.key == target.key }?.canArchive == true)
                    client.chatArchiveSessionTree(target.info)
                    refresh()
                    say("已归档会话树")
                }
            }) { Text("确认归档") } },
            dismissButton = { TextButton(onClick = { tree = null }) { Text("取消") } })
    }
    if (toDelete.isNotEmpty()) {
        val targets = toDelete
        AlertDialog(
            onDismissRequest = { if (!busy) toDelete = emptyList() },
            title = { Text("永久删除 ${targets.size} 个会话？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    targets.take(3).forEach { SingleTitle(it.info.title, scroll = false) }
                    if (targets.size > 3) Text("还有 ${targets.size - 3} 个")
                    Text("这些已归档的会话将从服务器删除，无法撤销。")
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { toDelete = emptyList() }) { Text("取消") } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    toDelete = emptyList()
                    submit { executeBatch(CatalogBulkAction.DELETE_ARCHIVED, targets) }
                }) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
        )
    }

    rename?.let { target ->
        val name = catalogRenameName(target.text, target.row.info.name)
        AlertDialog(
            onDismissRequest = { if (!busy) rename = null },
            title = { Text("重命名会话") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = target.text,
                        onValueChange = { rename = target.copy(text = it, error = null) },
                        enabled = !busy, label = { Text("新名称") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    target.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { rename = null }) { Text("取消") } },
            confirmButton = {
                TextButton(enabled = !busy && name != null, onClick = {
                    val submitted = requireNotNull(name)
                    rename = target.copy(error = null)
                    submit {
                        try {
                            client.renameCatalogSession(target.row.key, submitted)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            rename = target.copy(error = e.message ?: "重命名失败，请重试。")
                            return@submit
                        }
                        installRows(rows.map {
                            if (it.key == target.row.key) it.copy(info = it.info.copy(name = submitted)) else it
                        })
                        rename = null
                        say("会话已重命名")
                    }
                }) { Text(if (busy) "保存中…" else "保存") }
            },
        )
    }
}
