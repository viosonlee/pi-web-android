package org.viosonlee.piweb.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.viosonlee.piweb.api.GitChangeRow
import org.viosonlee.piweb.api.GitChangeView
import org.viosonlee.piweb.api.GitState
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.PiWebException
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.UnifiedGitLineKind
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.WorkspaceGitApi
import org.viosonlee.piweb.api.WorkspaceGitDiff
import org.viosonlee.piweb.api.WorkspaceGitFile
import org.viosonlee.piweb.api.WorkspaceGitStatus
import org.viosonlee.piweb.api.buildGitChangeHierarchy
import org.viosonlee.piweb.api.unifiedGitPreview

@Composable
internal fun WorkspaceGitScreen(client: PiWebClient, project: Project, workspace: Workspace, onBack: () -> Unit) {
    val api = remember(client, project.id, workspace.id) { WorkspaceGitApi(client, project.id, workspace.id) }
    var status by remember(api) { mutableStateOf<WorkspaceGitStatus?>(null) }
    var selected by remember(api) { mutableStateOf<WorkspaceGitFile?>(null) }
    var generation by remember(api) { mutableIntStateOf(0) }
    var loading by remember(api) { mutableStateOf(true) }
    var error by remember(api) { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf(GitChangeView.LIST) }
    var expandedPaths by remember(api) { mutableStateOf(emptySet<String>()) }

    fun switchView(next: GitChangeView) {
        if (next != view) {
            view = next
            expandedPaths = emptySet()
        }
    }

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
        if (summary.files.isEmpty()) {
            Text("没有待提交的文件变更。")
            return@Column
        }
        val hierarchy = remember(summary, view) { buildGitChangeHierarchy(summary.files, summary.submodules, view) }
        val visible = remember(hierarchy, expandedPaths) { hierarchy.visibleRows(expandedPaths) }
        val expandable = hierarchy.expandablePaths
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { switchView(GitChangeView.LIST) }, enabled = view != GitChangeView.LIST) { Text("列表") }
            TextButton(onClick = { switchView(GitChangeView.TREE) }, enabled = view != GitChangeView.TREE) { Text("树形") }
            if (expandable.isNotEmpty()) {
                val allExpanded = expandable.all(expandedPaths::contains)
                TextButton(onClick = { expandedPaths = if (allExpanded) emptySet() else expandable.toSet() }) {
                    Text(if (allExpanded) "全部折叠" else "全部展开")
                }
            }
        }
        LazyColumn {
            items(visible, key = GitChangeRow::key) { row ->
                // パスの深さは保持し、小画面ではインデントの表示幅だけを制限する。
                val inset = (row.depth.coerceAtMost(8) * 12).dp
                when (row) {
                    is GitChangeRow.Directory -> {
                        val open = row.path in expandedPaths
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                expandedPaths = if (open) expandedPaths - row.path else expandedPaths + row.path
                            }.semantics { stateDescription = if (open) "已展开" else "已折叠" }
                                .padding(start = inset, top = 10.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (open) "▾" else "▸")
                            Text(row.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (row.submodule) Text("子模块", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    is GitChangeRow.File -> GitChangeFileRow(row, inset, !loading && error == null) {
                        selected = row.change
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun GitChangeFileRow(
    row: GitChangeRow.File,
    inset: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val change = row.change
    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        .padding(start = inset, top = 12.dp, bottom = 12.dp)) {
        Text(row.label, style = MaterialTheme.typography.bodyLarge)
        change.oldPath?.let { Text("原路径：$it", style = MaterialTheme.typography.bodySmall) }
        Text("暂存：${change.index.label()}  ·  工作树：${change.workingTree.label()}",
            style = MaterialTheme.typography.bodySmall)
        if (change.submoduleFrom != null && change.submoduleTo != null &&
            row.label != "${change.submoduleFrom} → ${change.submoduleTo}"
        ) {
            Text("子模块：${change.submoduleFrom} → ${change.submoduleTo}", style = MaterialTheme.typography.bodySmall)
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
    val preview = remember(diff) { unifiedGitPreview(diff.text, diff.truncated) }
    if (preview.truncated) Text("差异过长，仅显示部分内容。")
    if (diff.text.isEmpty()) {
        Text("此处没有差异。")
        return
    }
    val context = LocalContext.current
    if (diff.text.length <= MAX_GIT_CLIPBOARD_CHARS) {
        TextButton(onClick = {
            // サーバーが返した原文を改変せずにコピー。行番号や表示上限を混ぜない。
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Git 差异", diff.text))
        }) { Text(if (diff.truncated) "复制已返回差异" else "复制差异正文") }
    } else {
        Text("差异太大，不能一次复制，可长按正文分段复制。", style = MaterialTheme.typography.bodySmall)
    }
    Text("左：旧行号 · 右：新行号", style = MaterialTheme.typography.bodySmall)
    val horizontal = rememberScrollState()
    val style = MaterialTheme.typography.bodySmall
    val digitWidth = with(LocalDensity.current) { style.fontSize.toDp() }
    val gutterWidth = digitWidth * (preview.lineNumberDigits + 1)
    val colors = MaterialTheme.colorScheme
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(horizontal)) {
            items(preview.lines) { line ->
                val color = when (line.kind) {
                    UnifiedGitLineKind.ADD -> colors.primary
                    UnifiedGitLineKind.REMOVE -> colors.error
                    UnifiedGitLineKind.HUNK -> colors.secondary
                    UnifiedGitLineKind.META, UnifiedGitLineKind.MARKER -> colors.onSurfaceVariant
                    UnifiedGitLineKind.CONTEXT -> colors.onSurface
                }
                Row(verticalAlignment = Alignment.Top) {
                    DisableSelection {
                        for (number in listOf(line.oldNumber, line.newNumber)) {
                            Text(number?.toString().orEmpty(), modifier = Modifier.width(gutterWidth)
                                .background(colors.surfaceVariant).padding(end = 4.dp),
                                color = colors.onSurfaceVariant, fontFamily = FontFamily.Monospace,
                                style = style, textAlign = TextAlign.End, softWrap = false)
                        }
                    }
                    Text(line.text, modifier = Modifier.padding(start = 8.dp), color = color,
                        fontFamily = FontFamily.Monospace, style = style, softWrap = false)
                }
            }
        }
    }
}

// Android のクリップボードは Binder に載るため、UTF-16 の転送量に余裕を残す。
private const val MAX_GIT_CLIPBOARD_CHARS = 192 * 1024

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
