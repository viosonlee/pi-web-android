package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Arrangement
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
