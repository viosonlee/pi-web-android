package org.viosonlee.piweb.api

import org.json.JSONObject

data class SessionTreeNode(val id: String, val parentId: String?, val kind: String, val summary: String, val label: String?)
data class SessionTreeRow(val node: SessionTreeNode, val depth: Int, val active: Boolean)
data class SessionTreeSnapshot(val nodes: List<SessionTreeNode>, val activeLeafId: String?, val activePathIds: Set<String>) {
    // 上流は先行順で返す。深い木でも再帰呼び出しを行わない。
    fun rows(): List<SessionTreeRow> {
        val levels = mutableMapOf<String, Int>()
        return nodes.map { node ->
            val depth = ((node.parentId?.let(levels::get) ?: -1) + 1).coerceAtMost(8)
            levels[node.id] = depth
            SessionTreeRow(node, depth, node.id in activePathIds)
        }
    }

    fun target(id: String): SessionTreeTarget {
        require(nodes.any { it.id == id }) { "所选节点不在当前会话树中" }
        return SessionTreeTarget(id, activeLeafId)
    }
}

data class SessionTreeTarget(val id: String, val expectedLeafId: String?)
data class SessionTreeNavigation(val cancelled: Boolean, val editorText: String?)
data class SessionTreeFork(val cancelled: Boolean, val session: SessionInfo?, val promptDraft: String?)

internal fun parseSessionTree(o: JSONObject): SessionTreeSnapshot {
    val entries = o.getJSONArray("nodes")
    val nodes = List(entries.length()) { index ->
        val node = entries.getJSONObject(index)
        SessionTreeNode(
            id = node.getString("id").also { require(it.isNotBlank()) },
            parentId = if (node.isNull("parentId")) null else node.getString("parentId"),
            kind = node.getString("kind"),
            summary = node.getString("summary"),
            label = node.opt("label") as? String,
        )
    }
    val ids = nodes.mapTo(mutableSetOf()) { it.id }
    require(ids.size == nodes.size) { "会话树包含重复节点" }
    require(o.has("activeLeafId")) { "会话树缺少活动位置" }
    val leaf = if (o.isNull("activeLeafId")) null else o.getString("activeLeafId")
    require(leaf == null || leaf in ids) { "会话树活动位置无效" }
    val path = o.getJSONArray("activePathIds")
    return SessionTreeSnapshot(nodes, leaf, List(path.length()) { path.getString(it) }.toSet())
}
