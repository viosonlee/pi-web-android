package org.viosonlee.piweb

import org.json.JSONArray

internal fun parseProjectOrder(raw: String?): List<String> = runCatching {
    val array = JSONArray(raw ?: return emptyList())
    (0 until array.length()).mapNotNull { (array.opt(it) as? String)?.takeIf(String::isNotBlank) }.distinct()
}.getOrDefault(emptyList())

internal fun encodeProjectOrder(ids: List<String>): String = JSONArray(ids.distinct()).toString()

internal fun orderedProjectIds(ids: List<String>, preferred: List<String>): List<String> {
    val available = ids.distinct()
    val availableSet = available.toSet()
    return preferred.filter { it in availableSet }.distinct() + available.filterNot { it in preferred }
}

internal fun moveProjectId(ids: List<String>, id: String, targetIndex: Int): List<String> {
    val from = ids.indexOf(id)
    if (from < 0 || ids.isEmpty()) return ids
    val destination = targetIndex.coerceIn(0, ids.lastIndex)
    if (from == destination) return ids
    return ids.toMutableList().apply { add(destination, removeAt(from)) }
}
