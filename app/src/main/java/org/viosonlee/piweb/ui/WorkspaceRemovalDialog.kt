package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import org.viosonlee.piweb.api.WorkspaceRemovalOffer
import org.viosonlee.piweb.api.WorkspaceRemovalResult
import org.viosonlee.piweb.api.WorkspaceRemovalRun
import org.viosonlee.piweb.api.WorkspaceRemovalStatus
import org.viosonlee.piweb.api.readWorkspaceRemovalStatus
import org.viosonlee.piweb.api.submitWorkspaceRemoval

/** 選択時の確認値で一度だけ送信し、古い確認値を自動で使い直さない。 */
@Composable
internal fun WorkspaceRemovalDialog(
    client: PiWebClient,
    offer: WorkspaceRemovalOffer,
    onDismiss: () -> Unit,
    onRun: (WorkspaceRemovalRun) -> Unit,
    onNeedsRefresh: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var submitted by remember(client, offer) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!submitted) onDismiss() },
        title = { Text("移除工作区？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(offer.label, style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Text(offer.path) }
                Text("工作区 ID：${offer.workspaceId}\n机器：${offer.machineId} · 提供方：${offer.providerId}",
                    style = MaterialTheme.typography.bodySmall)
                Text(offer.confirmation)
                Text("只请求服务端按当前条件移除，不会强制删除。受理后请查看任务状态并刷新列表。")
                if (submitted) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        dismissButton = { TextButton(enabled = !submitted, onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            TextButton(enabled = !submitted, onClick = {
                if (!submitted) {
                    submitted = true
                    scope.launch {
                        val result = try {
                            client.submitWorkspaceRemoval(offer)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            WorkspaceRemovalResult.NeedsRefresh("无法核实移除请求结果，请刷新后检查服务端状态。")
                        }
                        when (result) {
                            is WorkspaceRemovalResult.Run -> onRun(result.run)
                            is WorkspaceRemovalResult.NeedsRefresh -> onNeedsRefresh(result.reason)
                        }
                    }
                }
            }) { Text(if (submitted) "提交中…" else "确认移除", color = MaterialTheme.colorScheme.error) }
        },
    )
}

@Composable
internal fun WorkspaceRemovalStatusCard(
    client: PiWebClient,
    run: WorkspaceRemovalRun,
    onUpdate: (WorkspaceRemovalRun) -> Unit,
    onOutput: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.runtime.key(client, run.id) {
        val scope = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }
        var feedback by remember { mutableStateOf<String?>(null) }
        val finished = run.status == WorkspaceRemovalStatus.SUCCEEDED || run.status == WorkspaceRemovalStatus.FAILED
        val message = when (run.status) {
            WorkspaceRemovalStatus.QUEUED -> "移除任务排队中"
            WorkspaceRemovalStatus.RUNNING -> "移除任务执行中"
            WorkspaceRemovalStatus.SUCCEEDED -> "服务器报告移除成功"
            WorkspaceRemovalStatus.FAILED -> "工作区移除失败" + (run.exitCode?.let { "（退出码：$it）" } ?: "")
        }
        suspend fun refresh(open: Boolean) {
            if (checking) return
            checking = true
            feedback = null
            try {
                val updated = client.readWorkspaceRemovalStatus(run)
                if (updated == null) feedback = "未找到匹配的移除记录，请刷新"
                else {
                    if (!finished && (run.status != WorkspaceRemovalStatus.RUNNING ||
                            updated.status != WorkspaceRemovalStatus.QUEUED)) onUpdate(updated)
                    if (open) {
                        val found = client.workspaces(run.projectId).singleOrNull {
                            it.projectId == run.projectId && it.id == run.executionWorkspaceId
                        }
                        if (found != null) onOutput() else feedback = "执行任务的工作区已不可用"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback = "暂时无法查询。此操作不会重新提交移除。"
            } finally { checking = false }
        }
        androidx.compose.runtime.LaunchedEffect(run, client) {
            if (!finished) while (true) {
                kotlinx.coroutines.delay(4000)
                refresh(false)
            }
        }
        Column {
            Text(message, style = MaterialTheme.typography.labelLarge)
            Text(run.targetPath, style = MaterialTheme.typography.bodySmall)
            feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row {
                if (!finished) TextButton(enabled = !checking, onClick = { scope.launch { refresh(false) } }) {
                    Text(if (checking) "查询中…" else "查询移除状态")
                }
                TextButton(enabled = !checking, onClick = { scope.launch { refresh(true) } }) { Text("查看输出") }
                if (finished) TextButton(enabled = !checking, onClick = onDismiss) { Text("关闭状态") }
            }
        }
    }
}
