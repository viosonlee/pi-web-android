package org.viosonlee.piweb.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.viosonlee.piweb.api.GitState
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.PiWebException
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.WorkspaceGitApi
import org.viosonlee.piweb.api.WorkspaceGitDiff
import org.viosonlee.piweb.api.WorkspaceGitFile
import org.viosonlee.piweb.api.WorkspaceGitStatus

@Composable
internal fun WorkspaceGitScreen(client: PiWebClient, project: Project, workspace: Workspace, onBack: () -> Unit) {
    val api = remember(client, project.id, workspace.id) { WorkspaceGitApi(client, project.id, workspace.id) }
    var status by remember(api) { mutableStateOf<WorkspaceGitStatus?>(null) }
    var selected by remember(api) { mutableStateOf<WorkspaceGitFile?>(null) }
    var generation by remember(api) { mutableIntStateOf(0) }
    var loading by remember(api) { mutableStateOf(true) }
    var error by remember(api) { mutableStateOf<String?>(null) }

    LaunchedEffect(api, generation) {
        val requestGeneration = generation
        loading = true
        error = null
        try {
            status = api.status()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = (e as? PiWebException)?.message ?: "无法读取工作区的 Git 状态"
        } finally {
            if (generation == requestGeneration) loading = false
        }
    }

    val file = selected
    if (file != null) {
        BackHandler { selected = null }
        key(api, file) { WorkspaceGitDiffScreen(api, file) { selected = null } }
        return
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MobileHeader("Git", workspace.path, onBack) { ReloadButton(!loading) { generation++ } }
        val summary = status
        if (loading) Text("正在读取 Git 状态…")
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { generation++ }) { Text("重试 Git 状态") }
        }
        if (summary == null) return@Column
        if (!summary.isRepository) {
            Text("此工作区不在 Git 仓库中。")
            return@Column
        }
        summary.branch?.let { Text("分支：$it", style = MaterialTheme.typography.titleSmall) }
        summary.upstream?.let { Text("上游：$it") }
        if (summary.ahead != null || summary.behind != null) {
            Text("领先 ${summary.ahead ?: 0} · 落后 ${summary.behind ?: 0}")
        }
        if (summary.submodules.isNotEmpty()) Text("有变更的子模块：${summary.submodules.joinToString("、")}")
        if (summary.files.isEmpty()) Text("没有待提交的文件变更。")
        LazyColumn {
            items(summary.files) { change ->
                Column(Modifier.fillMaxWidth().clickable(enabled = !loading && error == null) { selected = change }
                    .padding(vertical = 12.dp)) {
                    Text(change.path, style = MaterialTheme.typography.bodyLarge)
                    change.oldPath?.let { Text("原路径：$it", style = MaterialTheme.typography.bodySmall) }
                    Text("暂存：${change.index.label()}  ·  工作树：${change.workingTree.label()}",
                        style = MaterialTheme.typography.bodySmall)
                    if (change.submoduleFrom != null && change.submoduleTo != null) {
                        Text("子模块：${change.submoduleFrom} → ${change.submoduleTo}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun WorkspaceGitDiffScreen(api: WorkspaceGitApi, file: WorkspaceGitFile, onBack: () -> Unit) {
    var staged by remember { mutableStateOf(file.workingTree == GitState.UNMODIFIED && file.index != GitState.UNMODIFIED) }
    var refresh by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MobileHeader("Git 差异", file.path, onBack) { ReloadButton { refresh++ } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { staged = false }, enabled = staged) { Text("未暂存") }
            TextButton(onClick = { staged = true }, enabled = !staged) { Text("已暂存") }
        }
        key(staged, refresh) {
            var diff by remember { mutableStateOf<WorkspaceGitDiff?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(api, file, staged) {
                try {
                    diff = api.diff(file, staged)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = (e as? PiWebException)?.message ?: "无法读取此文件的 Git 差异"
                }
            }
            val result = diff
            when {
                error != null -> {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { refresh++ }) { Text("重试 Git 差异") }
                }
                result == null -> Text("正在读取 Git 差异…")
                else -> GitDiffText(result)
            }
        }
    }
}

@Composable
private fun GitDiffText(diff: WorkspaceGitDiff) {
    val maxLines = 15_000
    val lines = remember(diff) { diff.text.lineSequence().take(maxLines + 1).toList() }
    val maxLineLength = 4_000
    if (diff.truncated || lines.size > maxLines || lines.any { it.length > maxLineLength }) {
        Text("差异过长，仅显示部分内容。")
    }
    if (diff.text.isEmpty()) {
        Text("此处没有差异。")
        return
    }
    val horizontal = rememberScrollState()
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(horizontal)) {
            items(lines.take(maxLines)) { line ->
                val colors = MaterialTheme.colorScheme
                val color = when {
                    !line.startsWith("+++") && line.startsWith('+') -> colors.primary
                    !line.startsWith("---") && line.startsWith('-') -> colors.error
                    line.startsWith("@@") -> colors.secondary
                    else -> colors.onSurface
                }
                Text(if (line.length <= maxLineLength) line else line.take(maxLineLength) + "…",
                    color = color, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall, softWrap = false)
            }
        }
    }
}

private fun GitState.label(): String = when (this) {
    GitState.UNMODIFIED -> "无"
    GitState.MODIFIED -> "修改"
    GitState.ADDED -> "新增"
    GitState.DELETED -> "删除"
    GitState.RENAMED -> "重命名"
    GitState.COPIED -> "复制"
    GitState.UNTRACKED -> "未跟踪"
    GitState.IGNORED -> "忽略"
    GitState.CONFLICTED -> "冲突"
}
