package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.CatalogSession
import org.viosonlee.piweb.api.CatalogSessionKey

/** Visible projection matching the Web list's collapsible agent-subsession groups. */
internal fun visibleCatalogRows(
    rows: List<CatalogSession>,
    expandedParents: Set<CatalogSessionKey>,
): List<CatalogSession> {
    val parentByChild = verifiedParentByChild(rows)
    val childrenByParent = parentByChild.entries.groupBy({ it.value }, { it.key })
    val rowByKey = rows.associateBy(CatalogSession::key)
    val result = mutableListOf<CatalogSession>()
    val visited = mutableSetOf<CatalogSessionKey>()

    fun append(row: CatalogSession) {
        if (!visited.add(row.key)) return
        result += row
        if (row.key in expandedParents) {
            childrenByParent[row.key].orEmpty().forEach { childKey ->
                rowByKey[childKey]?.let(::append)
            }
        } else if (row.key in childrenByParent) {
            // Collapsed children are intentionally omitted; they are not standalone roots.
        }
    }

    // Roots/unmatched rows retain server order, with verified children placed under their owner.
    rows.filter { it.key !in parentByChild }.forEach(::append)
    // A verified child is only reachable through its owner; don't append it as a root when collapsed.
    rows.filter { it.key !in parentByChild && it.key !in visited }.forEach(::append)
    return result
}

internal fun agentChildCounts(rows: List<CatalogSession>): Map<CatalogSessionKey, Int> =
    verifiedParentByChild(rows).values.groupingBy { it }.eachCount()

internal fun agentParentTitles(rows: List<CatalogSession>): Map<CatalogSessionKey, String> {
    val byKey = rows.associateBy(CatalogSession::key)
    return verifiedParentByChild(rows).mapNotNull { (child, parent) ->
        byKey[parent]?.info?.title?.takeIf(String::isNotBlank)?.let { child to it }
    }.toMap()
}

private fun verifiedParentByChild(rows: List<CatalogSession>): Map<CatalogSessionKey, CatalogSessionKey> {
    val byPath = rows.mapNotNull { row ->
        normalizeSessionPath(row.info.path)?.let { it to row }
    }.groupBy({ it.first }, { it.second })
    return rows.mapNotNull { row ->
        if (!row.agentSubsession) return@mapNotNull null
        val parentPath = normalizeSessionPath(row.parentSessionPath) ?: return@mapNotNull null
        val parent = byPath[parentPath]?.singleOrNull() ?: return@mapNotNull null
        if (parent.key == row.key) null else row.key to parent.key
    }.toMap()
}

private fun normalizeSessionPath(path: String?): String? =
    path?.trim()?.trimEnd('/', '\\')?.takeIf(String::isNotBlank)
