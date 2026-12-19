package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.FolderSource
import org.viosonlee.piweb.api.projectDirectories
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.WorktreeFlows
import org.viosonlee.piweb.api.WorktreePrep
import org.viosonlee.piweb.api.isWorktreeDestination
import org.viosonlee.piweb.api.projectSettings
import org.viosonlee.piweb.api.validateManualWorktreeCreation
import org.viosonlee.piweb.api.worktreeBranchSuggestion
import org.viosonlee.piweb.api.worktreeDestinationSuggestion
import org.viosonlee.piweb.api.worktreeFolderName

@Composable
internal fun WorkspaceWorktreeDialog(
    client: PiWebClient,
    project: Project,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onOpen: (Workspace, String?) -> Unit,
) {
    val api = remember(client, project.id) { WorktreeFlows(client, project.id) }
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<WorktreePrep?>(null) }
    var busy by remember { mutableStateOf(true) }
    var attempted by remember { mutableStateOf(false) }
    var parent by remember { mutableStateOf<String?>(null) }
    var configuredParent by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var browsing by remember { mutableStateOf(false) }
    var agent by remember { mutableStateOf(false) }
    var purpose by remember { mutableStateOf("") }
    var createdPath by remember { mutableStateOf<String?>(null) }
    var conversation by remember { mutableStateOf<Pair<String, String>?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var overrideDestination by remember { mutableStateOf<String?>(null) }
    var overrideBranch by remember { mutableStateOf<String?>(null) }
    var folderError by remember { mutableStateOf<String?>(null) }
    var folderRetry by remember { mutableStateOf(0) }
    val destination = overrideDestination ?: (chosen ?: parent)?.let { worktreeDestinationSuggestion(it, name) }.orEmpty()
    val branch = overrideBranch ?: worktreeBranchSuggestion(worktreeFolderName(name))
    var base by remember { mutableStateOf("HEAD") }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        try {
            details = api.prepare()
            agent = details?.manualRefs == null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = e.message ?: "无法读取工作树创建能力"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(api, folderRetry, details) {
        if (details == null) return@LaunchedEffect
        folderError = null
        try {
            val settings = client.projectSettings(project.id)
            ensureActive()
            parent = settings.effectiveFolder
            configuredParent = parent.takeUnless { settings.source == FolderSource.SUGGESTED }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            folderError = e.message ?: "无法读取工作树默认目录"
        }
    }
    AlertDialog(
        modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth(0.92f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = { if (browsing) browsing = false else if (!busy) onDismiss() },
        title = { Text("新建 Git 工作树") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(project.name)
                details?.let { Text("主工作区：${it.workspacePath}") }
                if (details != null && !attempted && parent == null) {
                    if (folderError == null) {
                        Text("正在读取工作树默认目录")
                    } else {
                        Text("无法读取工作树默认目录：${folderError.orEmpty()}")
                        TextButton(onClick = { folderRetry++ }) { Text("重试读取目录") }
                    }
                }
                if (details != null && !attempted && parent != null) {
                    if (browsing) {
                        DirectoryBrowser(client, chosen ?: parent.orEmpty(), {
                            chosen = it
                            overrideDestination = null
                            browsing = false
                        }, { browsing = false })
                        return@Column
                    }
                    Text("默认目录：${parent.orEmpty()}")
                    if (details?.manualRefs != null) TextButton(enabled = !busy, onClick = { agent = !agent }) {
                        Text(if (agent) "切换到手动创建" else "交给 Agent 创建")
                    } else Text("此项目仅支持 Agent 代建")
                    if (agent) {
                        OutlinedTextField(purpose, { if (it.length <= 8000) purpose = it },
                            label = { Text("任务描述") }, enabled = !busy)
                        Text("将在主工作区启动会话，并让 Agent 创建工作树。")
                    } else {
                        OutlinedTextField(name, { if (it.length <= 255) name = it },
                            label = { Text("工作树名称") }, enabled = !busy, singleLine = true)
                        OutlinedTextField(destination, { overrideDestination = it }, label = { Text("服务器绝对路径") },
                            enabled = !busy, singleLine = true)
                        TextButton(enabled = !busy, onClick = { browsing = true }) { Text("浏览服务器目录") }
                        if (overrideDestination != null || chosen != null) {
                            TextButton(onClick = { overrideDestination = null; chosen = null }) { Text("恢复建议路径") }
                        }
                        OutlinedTextField(branch, { overrideBranch = it }, label = { Text("新分支名") }, enabled = !busy, singleLine = true)
                    }
                    OutlinedTextField(base, { base = it }, label = { Text("起始引用") }, enabled = !busy, singleLine = true)
                    val examples = (details?.manualRefs ?: details?.branches).orEmpty()
                    if (examples.isNotEmpty()) Text("可用引用：${examples.joinToString("、")}")
                }
                if (busy) Text(when { createdPath != null || conversation != null -> "正在定位工作区…"; attempted -> "正在提交…"; else -> "正在读取工作树能力…" })
                message?.let { Text(it) }
                openError?.let { Text(it) }
            }
        },
        confirmButton = {
            if (createdPath != null || conversation != null) TextButton(enabled = !busy, onClick = {
                if (busy) return@TextButton
                busy = true
                openError = null
                scope.launch {
                    try {
                        val target = conversation
                        val found = client.workspaces(project.id, requireIdentity = true).singleOrNull {
                            it.projectId == project.id && it.id.isNotBlank() && it.path.isNotBlank() &&
                                if (target == null) !it.isMain && it.path == createdPath else it.id == target.first
                        }
                        ensureActive()
                        if (found == null) openError = "尚未在此项目找到唯一匹配的工作区，请稍后重试打开。"
                        else onOpen(found, target?.second)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        openError = "读取工作区失败，请重试打开。不会再次创建。"
                    } finally { busy = false }
                }
            }) { Text(if (conversation == null) "打开工作区" else "打开会话") }
            else if (!browsing && !attempted && details != null) TextButton(
                enabled = !busy && parent != null && base.isNotBlank() &&
                    (if (agent) purpose.isNotBlank() else worktreeFolderName(name).isNotEmpty() &&
                    isWorktreeDestination(destination.trim()) && branch.isNotBlank()),
                onClick = {
                    if (!busy && !attempted) {
                        val destinationInput = destination
                        val branchInput = branch
                        val baseInput = base
                        val isAgent = agent
                        val purposeInput = purpose
                        val parentInput = configuredParent
                        if (!isAgent) {
                            try {
                                validateManualWorktreeCreation(destinationInput, branchInput, baseInput)
                            } catch (e: IllegalArgumentException) {
                                message = e.message ?: "请检查工作树创建参数"
                                return@TextButton
                            }
                        }
                        message = null
                        busy = true
                        attempted = true
                        scope.launch {
                            try {
                                if (isAgent) {
                                    conversation = api.dispatch(baseInput, purposeInput, parentInput)
                                    message = "已启动 Agent 会话"
                                    return@launch
                                }
                                val result = api.create(destinationInput, branchInput, baseInput)
                                createdPath = result.path
                                onRefresh()
                                message = "工作树已创建：${result.path}" +
                                    (result.warning?.let { "\n$it" } ?: "") +
                                    "\n关闭后可在项目的工作区列表中查看。"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = "${e.message ?: "创建结果未确认"}\n请先刷新工作区检查结果，再决定是否重试，避免重复创建。"
                                onRefresh()
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            ) { Text(if (agent) "启动 Agent" else "确认创建") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(if (attempted) "关闭" else "取消") } },
    )
}

@Composable
private fun DirectoryBrowser(client: PiWebClient, initial: String, select: (String) -> Unit, close: () -> Unit) {
    fun prefix(path: String) = if (path.endsWith('/') || path.endsWith('\\')) path
        else path + if (path.contains('\\') && !path.startsWith('/')) "\\" else "/"
    var query by remember { mutableStateOf(prefix(initial)) }
    var retry by remember { mutableStateOf(0) }
    var options by remember(query, retry) { mutableStateOf<List<String>?>(null) }
    var error by remember(query, retry) { mutableStateOf(false) }
    LaunchedEffect(client, query, retry) {
        try {
            kotlinx.coroutines.delay(180)
            val paths = client.projectDirectories(query, client.defaultMachineId)
            ensureActive()
            options = paths
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { error = true }
    }
    Text("选择父目录")
    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("服务器目录") })
    TextButton(enabled = worktreeDestinationSuggestion(query, "test").isNotEmpty(),
        onClick = { select(query) }) { Text("使用此目录") }
    TextButton(onClick = close) { Text("返回创建表单") }
    if (error) TextButton(onClick = { retry++ }) { Text("加载失败，重试") }
    else if (options == null) Text("正在查询…")
    else if (options.isNullOrEmpty()) Text("未找到子目录")
    options.orEmpty().forEach { path ->
        TextButton(onClick = { query = prefix(path) }) { Text(path) }
    }
}
