package org.viosonlee.piweb.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.viosonlee.piweb.api.*

@Composable
internal fun WorkspaceTasksPanel(client: PiWebClient, workspace: Workspace, close: () -> Unit) {
    val runner = remember(client, workspace) { TaskRunner(client, workspace) }
    var tasks by remember { mutableStateOf(emptyList<WorkspaceTask>()) }
    var runs by remember { mutableStateOf(emptyList<TaskRun>()) }
    var confirm by remember { mutableStateOf<WorkspaceTask?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    selected?.let { terminal ->
        TerminalScreen(client, workspace.projectId, workspace.id, workspace.path, terminal) {
            selected = null
            refresh++
        }
        return
    }
    BackHandler { close() }
    LaunchedEffect(refresh) {
        error = null
        busy = true
        tasks = emptyList()
        runs = emptyList()
        try {
            tasks = client.workspaceTasks(workspace)
            runs = runner.history()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (tasks.isEmpty()) e.message ?: "无法读取任务配置" else "无法读取运行记录"
        } finally { busy = false }
    }
    fun start(task: WorkspaceTask) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                selected = runner.run(task).terminal
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "未确认启动。请先刷新记录再决定是否重试。\n${e.message.orEmpty()}"
            } finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        MobileHeader("工作区任务", workspace.path, close) { ReloadButton(!busy) { refresh++ } }
        Text(".pi-web/tasks.json", style = MaterialTheme.typography.labelMedium)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!busy && error == null && tasks.isEmpty()) Text("未配置项目任务")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tasks, key = { it.id }) { task ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        SingleTitle(listOfNotNull(task.group, task.title).joinToString(" · "))
                        task.description?.let { Text(it) }
                        SelectionContainer { Text(task.command) }
                        Button(enabled = !busy, onClick = { if (task.confirm) confirm = task else start(task) }) {
                            Text("运行任务")
                        }
                    }
                }
            }
            if (runs.isNotEmpty()) item { Text("运行记录", style = MaterialTheme.typography.titleMedium) }
            items(runs) { run ->
                TextButton(enabled = !busy, onClick = { selected = run.terminal }) {
                    Text("${run.title} · ${run.status} · 查看输出")
                }
            }
        }
    }
    confirm?.let { task ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { SingleTitle(task.title) },
            text = { Text("${workspace.path}\n${task.command}", Modifier.verticalScroll(rememberScrollState())) },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
            confirmButton = { TextButton(onClick = { confirm = null; start(task) }) { Text("确认运行") } })
    }
}

@Composable
internal fun SchedulePanel(
    client: PiWebClient,
    w: Workspace,
    onOpenConversation: ((ResolvedScheduledConversation) -> Unit)? = null,
    close: () -> Unit,
) {
    var filter by remember { mutableStateOf(ScheduleFilter()) }
    var page by remember { mutableStateOf(SchedulePage()) }
    var revision by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf(emptyList<ScheduleItem>()) }
    var next by remember { mutableStateOf<SchedulePage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<ScheduleItem?>(null) }
    var edit by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    var navigationError by remember { mutableStateOf<String?>(null) }
    val navigation = remember(client, w.id, w.projectId) { UiRequestEpoch() }
    val latestOpenConversation by rememberUpdatedState(onOpenConversation)
    val scope = rememberCoroutineScope()
    fun invalidateNavigation() {
        navigation.advance()
        opening = false
        navigationError = null
    }
    fun openConversation(ref: ScheduledConversationRef) {
        if (opening || busy) return
        val request = navigation.advance()
        opening = true
        navigationError = null
        scope.launch {
            try {
                val hit = client.resolveScheduledConversation(ref)
                ensureActive()
                if (navigation.current(request)) {
                    if (hit == null) navigationError = "无法打开此运行对应的会话"
                    else latestOpenConversation?.invoke(hit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (navigation.current(request)) navigationError = "无法打开此运行对应的会话"
            } finally {
                if (navigation.current(request)) opening = false
            }
        }
    }
    val back = {
        invalidateNavigation()
        if (filter.history) {
            filter = ScheduleFilter(scope = filter.scope)
            page = SchedulePage()
        } else close()
    }
    BackHandler(onBack = back)
    LaunchedEffect(filter, page, revision) {
        busy = true
        error = null
        data = emptyList()
        next = null
        try {
            val response = client.schedule(w, filter, page)
            data = response.first
            next = response.second
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "无法读取定时任务"
        } finally { busy = false }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        MobileHeader(if (filter.history) "运行历史" else "定时任务", filter.task ?: filter.scope, back) {
            ReloadButton(!busy) { invalidateNavigation(); page = SchedulePage(); revision++ }
        }
        Row {
            TextButton(onClick = { invalidateNavigation(); edit = true }) { Text("筛选") }
            if (!filter.history) TextButton(onClick = {
                invalidateNavigation()
                filter = filter.copy(history = true)
                page = SchedulePage()
            }) { Text("全部运行历史") }
            if (page.offset > 0) TextButton(enabled = !busy, onClick = {
                invalidateNavigation()
                page = page.copy(offset = (page.offset - 20).coerceAtLeast(0))
            }) { Text("上一页") }
            next?.let { cursor -> TextButton(onClick = { invalidateNavigation(); page = cursor }) { Text("下一页") } }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        navigationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (opening) Text("正在打开会话…")
        if (!busy && error == null && data.isEmpty()) Text("没有符合条件的记录")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(data) { row ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        SingleTitle(row.title)
                        SelectionContainer { Text(row.description) }
                        Row {
                            TextButton(onClick = { invalidateNavigation(); detail = row }) { Text("查看提示词") }
                            if (!filter.history) TextButton(onClick = {
                                invalidateNavigation()
                                filter = filter.copy(history = true, task = row.id)
                                page = SchedulePage()
                            }) { Text("任务历史") }
                        }
                        row.conversation?.takeIf { onOpenConversation != null }?.let { ref ->
                            TextButton(enabled = !busy && !opening, onClick = { openConversation(ref) }) {
                                Text("打开会话")
                            }
                        }
                    }
                }
            }
        }
    }
    if (edit) {
        var draft by remember { mutableStateOf(filter) }
        AlertDialog(onDismissRequest = { edit = false }, title = { Text("筛选") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (draft.task == null) listOf("全部", "当前项目", "当前工作区").forEach { value ->
                    TextButton(onClick = { draft = draft.copy(scope = value) }) {
                        Text(if (draft.scope == value) "✓ $value" else value)
                    }
                }
                if (draft.history) {
                    OutlinedTextField(draft.from, { draft = draft.copy(from = it) }, label = { Text("起始日 yyyy-MM-dd") })
                    OutlinedTextField(draft.through, { draft = draft.copy(through = it) }, label = { Text("结束日 yyyy-MM-dd") })
                    listOf("", "dispatching","dispatched","completed","errored","failed","uncertain").forEach { value ->
                        TextButton(onClick = { draft = draft.copy(status = value) }) {
                            Text((if (draft.status == value) "✓ " else "") + value.ifEmpty { "全部状态" })
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = {
            invalidateNavigation()
            edit = false
            page = SchedulePage()
            filter = draft
        }) { Text("应用") } },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("取消") } })
    }
    detail?.let { row ->
        var prompt by remember(row) { mutableStateOf("正在读取…") }
        LaunchedEffect(row) {
            prompt = try {
                val history = filter.history
                val response = client.pairedRequest("scheduled-tasks", if (history) "execution" else "inspect",
                    JSONObject().put(if (history) "executionId" else "taskId", row.id))
                (if (history) response.getJSONObject("task") else response).getString("prompt")
            } catch (e: CancellationException) { throw e } catch (_: Exception) { "无法读取提示词" }
        }
        AlertDialog(onDismissRequest = { detail = null }, title = { SingleTitle(row.title) },
            text = { SelectionContainer { Text(prompt, Modifier.verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}
