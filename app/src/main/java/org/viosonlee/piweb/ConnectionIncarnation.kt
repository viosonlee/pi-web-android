package org.viosonlee.piweb

import java.util.UUID

/** Metadata describes the exact stored record, not a server-supplied account identifier. */
internal data class IncarnationBinding(
    val gateway: String,
    val usableCredential: Boolean,
    val existing: String?,
)

internal data class IncarnationMigration(val rows: List<UUID?>, val current: UUID?)

internal fun canonicalIncarnation(raw: String): UUID? =
    runCatching { UUID.fromString(raw) }.getOrNull()?.takeIf {
        it.version() == 4 && it.variant() == 2 && it.toString() == raw
    }

/**
 * A candidate isn't published until the caller atomically commits all related settings.
 * currentIsExactAlias is true only when stored record, address and credential match in memory.
 */
internal fun planIncarnationMigration(
    rows: List<IncarnationBinding>,
    current: IncarnationBinding?,
    currentIsExactAlias: Boolean,
    create: () -> UUID = UUID::randomUUID,
): IncarnationMigration {
    val duplicateAddresses = rows.groupingBy { it.gateway }.eachCount().filterValues { it > 1 }.keys
    val storedIds = rows.mapNotNull { it.existing?.let(::canonicalIncarnation) }
    val duplicateIds = storedIds.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val occupied = storedIds.toMutableSet()
    val currentMarker = current?.existing?.let(::canonicalIncarnation)
    currentMarker?.let(occupied::add)
    fun fresh(): UUID? = create().takeIf { it.version() == 4 && it.variant() == 2 && occupied.add(it) }
    fun valid(slot: IncarnationBinding): Boolean =
        slot.usableCredential && slot.gateway.isNotBlank() && slot.gateway !in duplicateAddresses
    fun retained(slot: IncarnationBinding): UUID? = slot.existing?.let(::canonicalIncarnation)
        ?.takeUnless { it in duplicateIds }
    val matching = current?.let { loaded -> rows.indices.filter { rows[it].gateway == loaded.gateway } }.orEmpty()
    val aliasIndex = matching.singleOrNull()?.takeIf { currentIsExactAlias }
    val conflictIndexes = if (aliasIndex == null) matching.toSet() else emptySet()
    val rowIds = rows.mapIndexed { index, slot ->
        if (!valid(slot) || index in conflictIndexes) return@mapIndexed null
        if (index == aliasIndex) {
            val live = checkNotNull(current)
            if (!valid(live)) return@mapIndexed null
            // Do not silently heal partially written, malformed, or conflicting ownership.
            if (slot.existing == null && live.existing == null) fresh()
            else if (slot.existing == live.existing) retained(slot)
            else null
        } else if (slot.existing == null) fresh()
        else retained(slot)?.takeUnless { it == currentMarker }
    }
    val selected = when {
        current == null || !valid(current) -> null
        aliasIndex != null -> rowIds[aliasIndex]
        matching.isNotEmpty() -> null
        current.existing == null -> fresh()
        else -> retained(current)?.takeUnless { it in storedIds }
    }
    return IncarnationMigration(rowIds, selected)
}
