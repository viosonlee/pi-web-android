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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import org.viosonlee.piweb.api.GitInlineRange
import org.viosonlee.piweb.api.gitInlineChangedRanges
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
internal fun WorkspaceGitScreen(
    client: PiWebClient, project: Project, workspace: Workspace,
    refreshIntervalMillis: Long = 8_000L,
    initialDiff: RememberedGitChange? = null,
    onDiffChanged: (RememberedGitChange?) -> Unit = {},
    onBack: () -> Unit,
) {
    val api = remember(client, project.id, workspace.id) { WorkspaceGitApi(client, project.id, workspace.id) }
    var status by remember(api) { mutableStateOf<WorkspaceGitStatus?>(null) }
    var selected by remember(api) { mutableStateOf<WorkspaceGitFile?>(null) }
    var rememberedSelection by remember(api) { mutableStateOf(initialDiff) }
    var statusEpoch by remember(api) { mutableStateOf(0L) }
    var diffEpoch by remember(api) { mutableStateOf(0L) }
    var staged by remember(api) { mutableStateOf(false) }
    var diff by remember(api) { mutableStateOf<WorkspaceGitDiff?>(null) }
    var diffError by remember(api) { mutableStateOf<String?>(null) }
    val refreshes = remember(api) { GitRefreshQueue() }
    val owner = LocalView.current.findViewTreeLifecycleOwner()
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

    fun requestStatus() {
        statusEpoch++
        loading = true
        refreshes.requestStatus()
    }

    fun requestDiff(clear: Boolean) {
        diffEpoch++
        if (clear) diff = null
        diffError = null
        refreshes.requestDiff()
    }

    fun closeDiff() {
        diffEpoch++
        selected = null
        diff = null
        diffError = null
    }

    LaunchedEffect(api, owner, refreshIntervalMillis) {
        suspend fun watch() {
            var work = refreshes.onVisible()
            while (true) {
                val request = work
                val statusTicket = statusEpoch
                val diffTicket = diffEpoch
                val file = selected
                val mode = staged
                var loadedStatus = false
                if (request.status) {
                    if (status == null) loading = true
                    try {
                        val next = api.status()
                        coroutineContext.ensureActive()
                        if (statusEpoch == statusTicket) {
                            status = next
                            error = null
                            loadedStatus = true
                            if (diffTicket == diffEpoch && selected === file) {
                                val restore = rememberedSelection
                                rememberedSelection = null
                                if (restore != null && file == null) {
                                    next.restoreRememberedGitChange(restore)?.let { verified ->
                                        selected = verified
                                        staged = verified.defaultStagedDiff()
                                        requestDiff(true)
                                    }
                                } else if (file != null) {
                                    val stillPresent = next.restoreRememberedGitChange(RememberedGitChange(file.path))
                                    if (stillPresent == null) closeDiff()
                                    else if (stillPresent != file) selected = stillPresent
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        coroutineContext.ensureActive()
                        if (statusEpoch == statusTicket) error =
                            (e as? PiWebException)?.message ?: "无法读取工作区的 Git 状态"
                    } finally {
                        if (statusEpoch == statusTicket) loading = false
                    }
                }
                val refreshVisibleDiff = request.automatic && loadedStatus && !refreshes.hasManualWork &&
                    status?.files?.any { it.path == file?.path } == true
                if (file != null && diffTicket == diffEpoch && (request.diff || refreshVisibleDiff)) {
                    try {
                        val next = api.diff(file, mode)
                        coroutineContext.ensureActive()
                        if (diffTicket == diffEpoch) {
                            diff = next
                            diffError = null
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        coroutineContext.ensureActive()
                        if (diffTicket == diffEpoch) diffError =
                            (e as? PiWebException)?.message ?: "无法读取此文件的 Git 差异"
                    }
                }
                work = refreshes.next(refreshIntervalMillis)
            }
        }
        // Network callbacks can complete on arbitrary threads; publish snapshots on Android Main.
        withContext(Dispatchers.Main.immediate) {
            if (owner == null) watch()
            else owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { watch() }
        }
    }

    val rememberedPath = selected?.path?.takeIf(::validRememberedGitPath)
    val statusKnown = status != null && rememberedSelection == null
    androidx.compose.runtime.SideEffect {
        if (statusKnown) onDiffChanged(rememberedPath?.let(::RememberedGitChange))
    }

    val file = selected
    if (file != null) {
        BackHandler { closeDiff() }
        WorkspaceGitDiffScreen(file, staged, diff, diffError, ::closeDiff, { requestDiff(false) }) { next ->
            staged = next
            requestDiff(true)
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MobileHeader("Git", workspace.path, onBack) { ReloadButton(!loading, reload = ::requestStatus) }
        val summary = status
        if (loading) Text("正在读取 Git 状态…")
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = ::requestStatus) { Text("重试 Git 状态") }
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
                    is GitChangeRow.File -> GitChangeFileRow(row, inset, !loading) {
                        selected = row.change
                        rememberedSelection = null
                        staged = row.change.defaultStagedDiff()
                        requestDiff(true)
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
private fun WorkspaceGitDiffScreen(
    file: WorkspaceGitFile, staged: Boolean, diff: WorkspaceGitDiff?, error: String?,
    onBack: () -> Unit, onReload: () -> Unit, onMode: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MobileHeader("Git 差异", file.path, onBack) { ReloadButton(reload = onReload) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onMode(false) }, enabled = staged) { Text("未暂存") }
            TextButton(onClick = { onMode(true) }, enabled = !staged) { Text("已暂存") }
        }
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onReload) { Text("重试 Git 差异") }
        }
        if (diff != null) GitDiffText(diff)
        else if (error == null) Text("正在读取 Git 差异…")
    }
}

@Composable
private fun GitDiffText(diff: WorkspaceGitDiff) {
    val preview = remember(diff) { unifiedGitPreview(diff.text, diff.truncated) }
    var marks by remember(preview) { mutableStateOf<Map<Int, List<GitInlineRange>>>(emptyMap()) }
    LaunchedEffect(preview) {
        withContext(Dispatchers.Main.immediate) {
            marks = withContext(Dispatchers.Default) { gitInlineChangedRanges(preview.lines) }
        }
    }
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
            itemsIndexed(preview.lines) { index, line ->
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
                    val ranges = marks[index].orEmpty()
                    val emphasized = remember(line.text, ranges, color, colors.onSurface) {
                        buildAnnotatedString {
                            append(line.text)
                            ranges.forEach { range ->
                                addStyle(SpanStyle(background = color.copy(alpha = 0.34f), color = colors.onSurface),
                                    range.start, range.endExclusive)
                            }
                        }
                    }
                    Text(emphasized, modifier = Modifier.padding(start = 8.dp), color = color,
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
