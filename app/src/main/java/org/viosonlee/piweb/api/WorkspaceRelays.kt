package org.viosonlee.piweb.api

import java.io.IOException
import java.net.URLEncoder
import java.text.Collator
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject

private const val RELAY_ROOT = ".pi-web/relays"
private const val MAX_JSON = 4L * 1024 * 1024
private const val MAX_DOCS = 200
private const val MAX_DIRS = 50
private const val MAX_DEPTH = 5
private val anchors = listOf("status.md", "charter.md", "operations.md", "log.md")
private val missingErrors = setOf("Path does not exist", "Path is not a directory")

internal data class RelayPacket(val name: String, val path: String, val modifiedAt: Instant?)
internal data class RelayIndex(val packets: List<RelayPacket>, val partial: Boolean)
internal data class RelayNode(
    val name: String, val path: String, val directory: Boolean, val children: List<RelayNode> = emptyList(),
) {
    fun files(): Sequence<RelayNode> = if (directory) children.asSequence().flatMap { it.files() } else sequenceOf(this)
}
internal data class RelayDocuments(val nodes: List<RelayNode>, val partial: Boolean) {
    val files get() = nodes.asSequence().flatMap { it.files() }
}
internal data class RelayDocument(val text: String, val binary: Boolean, val truncated: Boolean)
internal class MissingRelayPath : IOException("文件或目录已不存在")

/** Only the current machine's manifest can enable this optional read-only panel. */
internal suspend fun PiWebClient.workspaceRelays(projectId: String, workspaceId: String): WorkspaceRelays? {
    val prefix = if (defaultMachineId == LOCAL_MACHINE_ID) "" else "${machineApiPath(defaultMachineId)}/"
    val entries = relayJson(newScopedReadCall("${prefix}pi-web-plugins/manifest.json", "GET")).getJSONArray("plugins")
    return when ((0 until entries.length()).count { entries.optJSONObject(it)?.opt("id") == "relays" }) {
        0 -> null
        1 -> WorkspaceRelays(this, projectId, workspaceId)
        else -> throw IOException("Relays 插件列表无效")
    }
}

internal class WorkspaceRelays(private val client: PiWebClient, projectId: String, workspaceId: String) {
    private val prefix = machineWorkspacePath(client.defaultMachineId, projectId, workspaceId)
    private data class Listing(val entries: List<Entry>, val partial: Boolean)
    private data class Entry(val node: RelayNode, val modifiedAt: Instant?)

    suspend fun index(): RelayIndex {
        val root = try { listing(RELAY_ROOT) } catch (_: MissingRelayPath) { return RelayIndex(emptyList(), false) }
        val byName = nameOrder()
        val packets = root.entries.filter { it.node.directory }
            .map { RelayPacket(it.node.name, it.node.path, it.modifiedAt) }
            .sortedWith(compareByDescending<RelayPacket> { it.modifiedAt }.thenComparator { a, b -> byName.compare(a.name, b.name) })
        return RelayIndex(packets, root.partial)
    }

    suspend fun documents(packet: RelayPacket): RelayDocuments {
        require(childPath(RELAY_ROOT, packet.name) == packet.path)
        return documentsAt(packet.path)
    }

    suspend fun linkedDocuments(identity: RelaySessionIdentity): RelayDocuments = documentsAt(identity.packetPath)

    private suspend fun documentsAt(path: String): RelayDocuments {
        val root = listing(path)
        var partial = root.partial
        var files = 0
        var directories = 0
        val deadline = System.nanoTime() + 30_000_000_000L
        val byName = nameOrder()
        suspend fun walk(listing: Listing, depth: Int): List<RelayNode> {
            if (listing.partial) partial = true
            val children = listing.entries.map(Entry::node)
            fun rank(node: RelayNode): Int =
                if (depth != 0) 0 else anchors.indexOf(node.name).takeIf { it >= 0 } ?: anchors.size
            val fileNodes = children.filterNot(RelayNode::directory)
                .sortedWith(compareBy<RelayNode> { rank(it) }.thenComparator { a, b -> byName.compare(a.name, b.name) })
            val kept = fileNodes.take(MAX_DOCS - files)
            if (kept.size != fileNodes.size) partial = true
            files += kept.size
            val folders = children.filter(RelayNode::directory)
                .sortedWith { a, b -> byName.compare(a.name, b.name) }
            return kept + folders.map { node ->
                if (depth >= MAX_DEPTH || directories == MAX_DIRS || System.nanoTime() - deadline >= 0) {
                    partial = true
                    node
                } else {
                    directories++
                    val child = try {
                        listing(node.path)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        partial = true
                        null
                    }
                    if (child == null) node else node.copy(children = walk(child, depth + 1))
                }
            }
        }
        val nodes = walk(root, 0)
        return RelayDocuments(nodes, partial)
    }

    suspend fun read(tree: RelayDocuments, path: String): RelayDocument {
        require(tree.files.any { it.path == path })
        val json = get("file", path)
        if (json.opt("path") != path) throw IOException("文档路径与请求不符")
        val binary = json.opt("binary") as? Boolean ?: throw IOException("文档格式无效")
        val truncated = json.opt("truncated") as? Boolean ?: throw IOException("文档格式无效")
        val content = json.opt("content") as? String ?: throw IOException("文档内容无效")
        return RelayDocument(if (binary) "" else content, binary, truncated)
    }

    private suspend fun listing(path: String): Listing {
        val json = get("tree", path, "&metadata=full")
        if (json.opt("path") != path) throw IOException("目录路径与请求不符")
        val entries = json.getJSONArray("entries")
        var partial = json.opt("truncated") as? Boolean ?: throw IOException("目录格式无效")
        val grouped = (0 until entries.length()).mapNotNull {
            val entry = entries.optJSONObject(it)
            val name = entry?.opt("name") as? String
            val type = entry?.opt("type") as? String
            val child = name?.let { childPath(path, it) }
            if (entry == null || name == null || child == null || entry.opt("path") != child ||
                (type != "file" && type != "directory" && type != "symlink")) {
                partial = true
                null
            } else {
                val modified = (entry.opt("modifiedAt") as? String)?.let { stamp ->
                    runCatching { Instant.parse(stamp) }.getOrNull()
                }
                Entry(RelayNode(name, child, type == "directory"), modified) to type
            }
        }.groupBy { it.first.node.path }
        val list = grouped.values.mapNotNull { group ->
            val one = group.singleOrNull()
            if (one == null) partial = true
            one?.takeUnless { it.second == "symlink" }?.first
        }
        return Listing(list, partial)
    }

    private suspend fun get(endpoint: String, path: String, extra: String = ""): JSONObject {
        val encoded = URLEncoder.encode(path, "UTF-8")
        return relayJson(client.newScopedReadCall("$prefix/$endpoint?path=$encoded$extra", "GET"), workspaceFile = true)
    }
}

private fun nameOrder(): Comparator<String> {
    val compare = Collator.getInstance(Locale.getDefault())
    return Comparator { a, b -> compare.compare(a, b).takeIf { it != 0 } ?: a.compareTo(b) }
}

private fun childPath(parent: String, name: String): String? {
    if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) return null
    return "$parent/$name".takeIf { it.length <= 4096 }
}

private suspend fun relayJson(call: Call, workspaceFile: Boolean = false): JSONObject =
    suspendCancellableCoroutine { result ->
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (result.isActive) result.resumeWithException(IOException("无法连接 Relays 服务", e))
            }

            override fun onResponse(call: Call, response: Response) {
                val value = runCatching {
                    response.use {
                        if (!it.isSuccessful) {
                            if (workspaceFile && it.code in setOf(400, 404)) {
                                val error = runCatching { JSONObject(it.peekBody(4096).string()).opt("error") as? String }.getOrNull()
                                if (error in missingErrors) throw MissingRelayPath()
                            }
                            val message = when (it.code) {
                                401 -> "登录已失效"
                                403 -> "没有读取权限"
                                else -> "服务器拒绝读取"
                            }
                            throw IOException("$message（HTTP ${it.code}）")
                        }
                        val bytes = it.peekBody(MAX_JSON + 1).bytes()
                        if (bytes.size > MAX_JSON) throw IOException("Relays 响应超出预览大小上限")
                        JSONObject(bytes.decodeToString())
                    }
                }
                if (result.isActive) value.fold(result::resume, result::resumeWithException)
            }
        })
    }
