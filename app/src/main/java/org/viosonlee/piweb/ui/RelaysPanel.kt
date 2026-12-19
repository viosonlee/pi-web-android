package org.viosonlee.piweb.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.viosonlee.piweb.api.*

@Composable
internal fun WorkspaceRelaysPanel(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    linked: RelaySessionIdentity? = null,
    browseAll: () -> Unit = {},
    close: () -> Unit,
) = key(client, project.id, workspace.id, workspace.path, linked?.packetPath) {
        var revision by remember { mutableIntStateOf(0) }
        var api by remember { mutableStateOf<WorkspaceRelays?>(null) }
        var index by remember { mutableStateOf<RelayIndex?>(null) }
        var packet by remember { mutableStateOf<RelayPacket?>(null) }
        var tree by remember { mutableStateOf<RelayDocuments?>(null) }
        var document by remember { mutableStateOf<RelayNode?>(null) }
        var body by remember { mutableStateOf<RelayDocument?>(null) }
        var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
        var choosingPacket by remember { mutableStateOf(false) }
        var showingContents by remember { mutableStateOf(false) }
        var refreshing by remember { mutableStateOf(true) }
        var treeBusy by remember { mutableStateOf(false) }
        var bodyBusy by remember { mutableStateOf(false) }
        var indexError by remember { mutableStateOf<String?>(null) }
        var treeError by remember { mutableStateOf<String?>(null) }
        var bodyError by remember { mutableStateOf<String?>(null) }

        BackHandler(onBack = close)

        LaunchedEffect(revision) {
            refreshing = true
            indexError = null
            try {
                val source = client.workspaceRelays(project.id, workspace.id)
                val next = when {
                    source == null -> null
                    linked == null -> source.index()
                    else -> RelayIndex(listOf(RelayPacket(linked.relayName, linked.packetPath, null)), false)
                }
                currentCoroutineContext().ensureActive()
                api = source
                index = next
                val selected = next?.packets?.firstOrNull { it.path == packet?.path } ?: next?.packets?.firstOrNull()
                if (selected?.path != packet?.path) {
                    document = null
                    expanded = emptySet()
                }
                packet = selected
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                indexError = relayError(e)
                api = null
                index = null
            }
            refreshing = false
        }

        LaunchedEffect(api, packet?.path) {
            val source = api
            val selected = packet
            tree = null
            treeError = null
            treeBusy = source != null && selected != null
            if (source == null || selected == null) return@LaunchedEffect
            try {
                val next = if (linked == null) source.documents(selected) else source.linkedDocuments(linked)
                val first = next.files.firstOrNull { it.path == document?.path } ?: next.files.firstOrNull()
                currentCoroutineContext().ensureActive()
                if (api !== source || packet?.path != selected.path) return@LaunchedEffect
                expanded = if (first?.path != document?.path) {
                    first?.let { relayAncestors(selected, it) }.orEmpty()
                } else {
                    expanded.intersect(relayDirectories(next.nodes).toSet())
                }
                tree = next
                document = first
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (api !== source || packet?.path != selected.path) return@LaunchedEffect
                treeError = if (linked != null && e is MissingRelayPath) "此会话的交接包已不存在" else relayError(e)
            }
            treeBusy = false
        }

        LaunchedEffect(api, tree, document?.path) {
            val source = api
            val listing = tree
            val path = document?.path
            body = null
            bodyError = null
            bodyBusy = source != null && listing != null && path != null
            if (source == null || listing == null || path == null) return@LaunchedEffect
            try {
                val next = source.read(listing, path)
                currentCoroutineContext().ensureActive()
                if (api !== source || tree !== listing || document?.path != path) return@LaunchedEffect
                body = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (api !== source || tree !== listing || document?.path != path) return@LaunchedEffect
                bodyError = relayError(e)
            }
            bodyBusy = false
        }

        Column {
            MobileHeader("交接文档（Relays）", project.name, close) {
                ReloadButton(!refreshing) {
                    refreshing = true
                    api = null
                    tree = null
                    body = null
                    revision++
                }
            }
            if (refreshing || treeBusy || bodyBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val selected = packet
            val listing = tree
            if (!refreshing && indexError != null) RelayMessage(indexError.orEmpty())
            else if (!refreshing && index == null) RelayMessage("当前机器未启用 Relays 插件")
            else if (!refreshing && selected == null) RelayMessage("当前工作区没有交接文档包")
            if (index?.partial == true) RelayMessage("部分交接文档包未列出")
            if (linked != null && !refreshing && api != null) {
                TextButton(onClick = browseAll) { Text("所有交接包") }
            }
            if (!refreshing && indexError == null && selected != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (linked == null) {
                        TextButton(onClick = { choosingPacket = true }, modifier = Modifier.weight(1f)) {
                            Text("交接包：${selected.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Text("交接包：${selected.name}", Modifier.weight(1f).padding(12.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { showingContents = !showingContents }, enabled = listing != null) {
                        Text(if (showingContents) "正文" else "目录")
                    }
                }
                if (treeError != null) RelayMessage(treeError.orEmpty())
                if (listing?.partial == true) RelayMessage("部分目录或文档未列出")
                if (listing != null && listing.files.none()) RelayMessage("此交接包没有可读文档")
                if (listing != null && showingContents) {
                    val rows = visibleRelayRows(listing.nodes, expanded)
                    LazyColumn {
                        items(rows, key = { it.second.path }) { (depth, node) ->
                            TextButton(modifier = Modifier.padding(start = (depth * 12).dp), onClick = {
                                if (node.directory) {
                                    expanded = toggleRelayDirectory(expanded, node.path)
                                } else {
                                    if (document?.path != node.path) {
                                        body = null
                                        bodyError = null
                                        bodyBusy = true
                                        document = node
                                    }
                                    expanded = relayAncestors(selected, node)
                                    showingContents = false
                                }
                            }) {
                                val sign = if (node.directory) {
                                    if (node.path in expanded) "▾ "
                                    else if (document?.path?.startsWith("${node.path}/") == true) "▸ ✓ " else "▸ "
                                } else if (document?.path == node.path) "✓ " else ""
                                Text(sign + node.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (listing != null) {
                    val doc = document
                    val content = body
                    if (doc != null) key(doc.path) {
                        val formatted = remember(content, doc.name) {
                            content != null && !content.binary && relayMarkdown(doc.name, content.text)
                        }
                        val chunks = remember(content, formatted) {
                            if (content == null || content.binary || formatted) emptyList() else relayTextChunks(content.text)
                        }
                        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            item {
                                Text(doc.path.removePrefix("${selected.path}/"), style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (bodyError != null) item { RelayMessage(bodyError.orEmpty()) }
                            if (content?.truncated == true) item { RelayMessage("只显示文档开头：服务器已截断内容") }
                            if (content?.binary == true) item { RelayMessage("此文档是二进制文件，无法预览") }
                            if (content != null && !content.binary) {
                                if (formatted) item {
                                    SelectionContainer { MarkdownText(content.text, Modifier.padding(vertical = 8.dp)) }
                                } else items(chunks) { chunk ->
                                    SelectionContainer { Text(chunk) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (choosingPacket) AlertDialog(
            onDismissRequest = { choosingPacket = false },
            title = { Text("选择交接包") },
            text = {
                LazyColumn {
                    items(index?.packets.orEmpty(), key = RelayPacket::path) { item ->
                        TextButton(onClick = {
                            choosingPacket = false
                            if (packet?.path != item.path) {
                                tree = null
                                treeError = null
                                body = null
                                bodyError = null
                                document = null
                                expanded = emptySet()
                                showingContents = false
                                packet = item
                            }
                        }) {
                            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingPacket = false }) { Text("关闭") } },
        )
    }

@Composable
private fun RelayMessage(message: String) = Text(message, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

// MarkdownText renders native text only; links are decorative and no remote assets are loaded.
private fun relayMarkdown(name: String, text: String): Boolean = name.endsWith(".md", ignoreCase = true) &&
    text.isNotBlank() && text.length <= 32_768 && text.count { it == '\n' } <= 350

private fun relayTextChunks(text: String): List<String> {
    if (text.isEmpty()) return listOf("（空文档）")
    return buildList {
        var start = 0
        while (start < text.length) {
            var end = (start + 4096).coerceAtMost(text.length)
            if (end < text.length) {
                val line = text.lastIndexOf('\n', end - 1)
                if (line > start) end = line + 1
                else if (Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
            }
            add(text.substring(start, end).removeSuffix("\n"))
            start = end
        }
    }
}

private fun relayDirectories(nodes: List<RelayNode>): Sequence<String> =
    nodes.asSequence().filter(RelayNode::directory).flatMap { sequenceOf(it.path) + relayDirectories(it.children) }

private fun relayError(error: Exception): String =
    (error as? IOException)?.message ?: "Relays 响应无法读取，请刷新后重试"

private fun relayAncestors(packet: RelayPacket, document: RelayNode): Set<String> =
    document.path.removePrefix("${packet.path}/").split('/').dropLast(1).runningFold(packet.path) { p, n -> "$p/$n" }
        .drop(1).toSet()

internal fun toggleRelayDirectory(expanded: Set<String>, path: String): Set<String> {
    val parent = path.substringBeforeLast('/')
    if (path in expanded) return expanded.filterNot { it == path || it.startsWith("$path/") }.toSet()
    val siblings = expanded.filter { it.substringBeforeLast('/') == parent }
    return expanded.filterNot { entry -> siblings.any { entry == it || entry.startsWith("$it/") } }.toSet() + path
}

private fun visibleRelayRows(nodes: List<RelayNode>, expanded: Set<String>, depth: Int = 0): List<Pair<Int, RelayNode>> =
    nodes.flatMap { node ->
        listOf(depth to node) + if (node.path in expanded) visibleRelayRows(node.children, expanded, depth + 1) else emptyList()
    }
