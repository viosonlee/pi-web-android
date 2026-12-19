package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.WorktreeFlows
import org.viosonlee.piweb.api.WorktreePrep
import org.viosonlee.piweb.api.isWorktreeDestination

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
    var destination by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("") }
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
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建 Git 工作树") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(project.name)
                details?.let { Text("主工作区：${it.workspacePath}") }
                if (details?.manualRefs != null && !attempted) {
                    OutlinedTextField(destination, { destination = it }, label = { Text("服务器绝对路径") },
                        enabled = !busy, singleLine = true)
                    OutlinedTextField(branch, { branch = it }, label = { Text("新分支名") }, enabled = !busy, singleLine = true)
                    OutlinedTextField(base, { base = it }, label = { Text("起始引用") }, enabled = !busy, singleLine = true)
                    val examples = details?.manualRefs.orEmpty().take(5)
                    if (examples.isNotEmpty()) Text("可用引用：${examples.joinToString("、")}")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it) }
            }
        },
        confirmButton = {
            if (!attempted && details?.manualRefs != null) TextButton(
                enabled = !busy && isWorktreeDestination(destination.trim()) && branch.isNotBlank() && base.isNotBlank(),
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
