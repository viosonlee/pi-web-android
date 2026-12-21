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

internal data class ProjectDragCard(val id: String, val center: Float, val height: Float)

/** Project the synchronous order while LazyColumn is still laying out the previous order. */
internal fun projectDragCenters(ids: List<String>, cards: List<ProjectDragCard>, spacing: Float): Map<String, Float> {
    if (cards.isEmpty()) return emptyMap()
    val byId = cards.associateBy { it.id }
    val visibleOrder = ids.filter { it in byId }
    if (visibleOrder == cards.map { it.id }) return cards.associate { it.id to it.center }
    var top = cards.first().let { it.center - it.height / 2 }
    return visibleOrder.associateWith { id ->
        val height = byId.getValue(id).height
        (top + height / 2).also { top += height + spacing }
    }
}

/** Cross adjacent cards in the direction of travel, never the nearest center after a swap. */
internal fun reorderDraggedProject(
    ids: List<String>,
    id: String,
    center: Float,
    direction: Float,
    centers: Map<String, Float>,
    hysteresis: Float,
): List<String> {
    val from = ids.indexOf(id)
    if (from < 0 || direction == 0f) return ids
    val step = if (direction > 0f) 1 else -1
    var destination = from
    while (true) {
        val targetIndex = destination + step
        val target = ids.getOrNull(targetIndex) ?: break
        val boundary = centers[target] ?: break
        val crossed = if (step > 0) center > boundary + hysteresis else center < boundary - hysteresis
        if (!crossed) break
        destination = targetIndex
    }
    return moveProjectId(ids, id, destination)
}

internal fun moveProjectId(ids: List<String>, id: String, targetIndex: Int): List<String> {
    val from = ids.indexOf(id)
    if (from < 0 || ids.isEmpty()) return ids
    val destination = targetIndex.coerceIn(0, ids.lastIndex)
    if (from == destination) return ids
    return ids.toMutableList().apply { add(destination, removeAt(from)) }
}
