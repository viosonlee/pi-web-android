package org.viosonlee.piweb.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ProjectSettings
import org.viosonlee.piweb.api.projectSettings
import org.viosonlee.piweb.api.saveProjectSettings

@Composable
internal fun ProjectSettingsDialog(
    client: PiWebClient,
    project: Project,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var settings by remember(client, project.id) { mutableStateOf<ProjectSettings?>(null) }
    var name by remember(client, project.id) { mutableStateOf("") }
    var folder by remember(client, project.id) { mutableStateOf("") }
    var retry by remember(client, project.id) { mutableStateOf(0) }
    var error by remember(client, project.id) { mutableStateOf<String?>(null) }
    var saving by remember(client, project.id) { mutableStateOf(false) }
    LaunchedEffect(client, project.id, retry) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            error = null
            try {
                val loaded = client.projectSettings(project.id)
                ensureActive()
                name = loaded.project.name
                folder = loaded.overrideFolder.orEmpty()
                settings = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "无法读取项目设置"
            }
        }
    }
    val current = settings
    val patch = current?.patch(name, folder)
    val pathStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr)
    AlertDialog(
        modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth(0.92f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("项目设置") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(current?.project?.path ?: project.path, style = pathStyle)
                Text("仅影响当前机器上的这个项目。")
                if (current == null && error == null) Text("正在读取项目设置…")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (current != null) {
                    OutlinedTextField(name, { if (it.length <= 120) name = it },
                        label = { Text("项目名称") }, singleLine = true, enabled = !saving,
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(folder, { folder = it },
                        label = { Text("工作树默认目录") }, singleLine = true, enabled = !saving && !current.locked,
                        textStyle = pathStyle, modifier = Modifier.fillMaxWidth())
                    if (current.locked) {
                        Text(current.enforcedBy?.let { "由 $it 强制设置，不可修改。" } ?: "环境变量已锁定目录。")
                    } else {
                        Text("可填服务器绝对路径或项目相对路径；留空继承默认设置。")
                    }
                    Text("当前生效目录 · ${current.source.label}")
                    Text(current.effectiveFolder, style = pathStyle)
                }
            }
        },
        confirmButton = {
            if (current == null && error != null) {
                TextButton(onClick = { retry++ }) { Text("重试读取") }
            } else TextButton(enabled = patch != null && !saving, onClick = {
                if (!saving && patch != null) {
                    saving = true
                    error = null
                    scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        try {
                            client.saveProjectSettings(project.id, patch)
                            ensureActive()
                            onSaved()
                            onDismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "无法保存项目设置"
                        } finally {
                            saving = false
                        }
                    }
                }
            }) { Text(if (saving) "保存中" else "保存设置") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") } },
    )
}
