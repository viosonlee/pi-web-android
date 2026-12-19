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
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.WorktreeFlows
import org.viosonlee.piweb.api.WorktreePrep
import org.viosonlee.piweb.api.isWorktreeDestination
import org.viosonlee.piweb.api.projectSettings
import org.viosonlee.piweb.api.worktreeBranchSuggestion
import org.viosonlee.piweb.api.worktreeDestinationSuggestion
import org.viosonlee.piweb.api.worktreeFolderName

@Composable
internal fun WorkspaceWorktreeDialog(
    client: PiWebClient,
    project: Project,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val api = remember(client, project.id) { WorktreeFlows(client, project.id) }
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<WorktreePrep?>(null) }
    var busy by remember { mutableStateOf(true) }
    var attempted by remember { mutableStateOf(false) }
    var parent by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var overrideDestination by remember { mutableStateOf<String?>(null) }
    var overrideBranch by remember { mutableStateOf<String?>(null) }
    var folderError by remember { mutableStateOf<String?>(null) }
    var folderRetry by remember { mutableStateOf(0) }
    val destination = overrideDestination ?: parent?.let { worktreeDestinationSuggestion(it, name) }.orEmpty()
    val branch = overrideBranch ?: worktreeBranchSuggestion(worktreeFolderName(name))
    var base by remember { mutableStateOf("HEAD") }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        try {
            details = api.prepare()
            if (details?.manualRefs == null) message = "服务器不支持从此项目手动创建工作树。请确认项目登记在 Git 仓库根目录。"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = e.message ?: "无法读取工作树创建能力"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(api, folderRetry, details?.manualRefs != null) {
        if (details?.manualRefs == null) return@LaunchedEffect
        folderError = null
        try {
            val settings = client.projectSettings(project.id)
            ensureActive()
            parent = settings.effectiveFolder
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            folderError = e.message ?: "无法读取工作树默认目录"
        }
    }
    AlertDialog(
        modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth(0.92f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建 Git 工作树") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(project.name)
                details?.let { Text("主工作区：${it.workspacePath}") }
                if (details?.manualRefs != null && !attempted && parent == null) {
                    if (folderError == null) {
                        Text("正在读取工作树默认目录")
                    } else {
                        Text("无法读取工作树默认目录：${folderError.orEmpty()}")
                        TextButton(onClick = { folderRetry++ }) { Text("重试读取目录") }
                    }
                }
                if (details?.manualRefs != null && !attempted && parent != null) {
                    Text("默认目录：${parent.orEmpty()}")
                    OutlinedTextField(name, { if (it.length <= 255) name = it },
                        label = { Text("工作树名称") }, enabled = !busy, singleLine = true)
                    OutlinedTextField(destination, { overrideDestination = it }, label = { Text("服务器绝对路径") },
                        enabled = !busy, singleLine = true)
                    if (overrideDestination != null) {
                        TextButton(onClick = { overrideDestination = null }) { Text("恢复建议路径") }
                    }
                    OutlinedTextField(branch, { overrideBranch = it }, label = { Text("新分支名") }, enabled = !busy, singleLine = true)
                    OutlinedTextField(base, { base = it }, label = { Text("起始引用") }, enabled = !busy, singleLine = true)
                    val examples = details?.manualRefs.orEmpty().take(5)
                    if (examples.isNotEmpty()) Text("可用引用：${examples.joinToString("、")}")
                }
                if (busy) Text(if (attempted) "正在创建工作树…" else "正在读取工作树能力…")
                message?.let { Text(it) }
            }
        },
        confirmButton = {
            if (!attempted && details?.manualRefs != null) TextButton(
                enabled = !busy && parent != null && worktreeFolderName(name).isNotEmpty() &&
                    isWorktreeDestination(destination.trim()) && branch.isNotBlank() && base.isNotBlank(),
                onClick = {
                    if (!busy && !attempted) {
                        busy = true
                        attempted = true
                        scope.launch {
                            try {
                                val result = api.create(destination, branch, base)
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
            ) { Text("确认创建") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(if (attempted) "关闭" else "取消") } },
    )
}
