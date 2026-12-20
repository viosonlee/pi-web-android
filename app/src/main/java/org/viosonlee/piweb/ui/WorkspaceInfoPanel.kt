package org.viosonlee.piweb.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.WorkspaceProviderIdentity

@Composable
internal fun WorkspaceInfoPanel(project: Project, workspace: Workspace, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        MobileHeader("工作区信息", back = onBack)
        if (!workspace.infoIdentityVerified || workspace.projectId != project.id ||
            workspace.id.isBlank() || workspace.path.isBlank()) {
            Text("无法核实当前工作区")
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(workspace.label.ifBlank { "未命名工作区" }, style = MaterialTheme.typography.titleLarge)
            Text("项目：${project.name}")
            Text("类型：${workspaceProviderLabel(workspace.provider)}")
            if (workspace.isMain) Text("主工作区")
            Text("路径", style = MaterialTheme.typography.labelMedium)
            Text(workspace.path)
        }
    }
}

internal fun workspaceProviderLabel(provider: WorkspaceProviderIdentity): String = when (provider) {
    WorkspaceProviderIdentity.Folder -> "文件夹"
    WorkspaceProviderIdentity.Unverified -> "未核实"
    is WorkspaceProviderIdentity.Plugin -> "插件 · ${provider.id}"
}
