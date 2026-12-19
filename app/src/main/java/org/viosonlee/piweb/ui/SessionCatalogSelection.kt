package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.CatalogBulkAction
import org.viosonlee.piweb.api.CatalogBulkResult
import org.viosonlee.piweb.api.CatalogPins
import org.viosonlee.piweb.api.CatalogSession
import org.viosonlee.piweb.api.CatalogSessionKey

internal enum class CatalogSection(val archived: Boolean) { CURRENT(false), ARCHIVED(true) }

/** 選択が別タブや別の作業ディレクトリのセッションに流用されることを防ぐ。 */
internal data class CatalogSelection(
    val section: CatalogSection,
    val keys: Set<CatalogSessionKey> = emptySet(),
) {
    fun toggle(row: CatalogSession): CatalogSelection =
        if (row.info.archived != section.archived) this
        else copy(keys = if (row.key in keys) keys - row.key else keys + row.key)

    fun selectAll(rows: List<CatalogSession>): CatalogSelection =
        copy(keys = rows.filter { it.info.archived == section.archived }.mapTo(linkedSetOf(), CatalogSession::key))

    fun reconcile(rows: List<CatalogSession>): CatalogSelection =
        copy(keys = selectedRows(rows).mapTo(linkedSetOf(), CatalogSession::key))

    fun selectedRows(rows: List<CatalogSession>): List<CatalogSession> =
        rows.filter { it.key in keys && it.info.archived == section.archived }

    fun targets(action: CatalogBulkAction, rows: List<CatalogSession>): List<CatalogSession> =
        selectedRows(rows).filter {
            when (action) {
                CatalogBulkAction.ARCHIVE -> it.canArchive
                CatalogBulkAction.DELETE_ARCHIVED -> it.info.archived
            }
        }
}

internal data class CatalogBatchOutcome(val succeeded: List<CatalogSession>, val unsuccessful: List<CatalogSession>)

/** 応答の ID は cwd を持たないため、衝突時は表示状態を推測せず再取得に任せる。 */
internal fun catalogBatchOutcome(targets: List<CatalogSession>, result: CatalogBulkResult): CatalogBatchOutcome {
    val occurrences = targets.groupingBy { it.info.id }.eachCount()
    val failureIds = result.failures.mapTo(hashSetOf()) { it.sessionId }
    val (succeeded, unsuccessful) = targets.partition {
        val id = it.info.id
        occurrences[id] == 1 && id in result.succeededIds && id !in failureIds
    }
    return CatalogBatchOutcome(succeeded, unsuccessful)
}

internal fun orderCatalogRows(rows: List<CatalogSession>, pins: CatalogPins?): List<CatalogSession> {
    val byId = rows.filter(CatalogSession::canPin).associateBy { it.info.id }
    val orderedPins = pins?.ids.orEmpty().mapNotNull(byId::get)
    val pinnedKeys = orderedPins.mapTo(hashSetOf(), CatalogSession::key)
    return orderedPins + rows.filterNot { it.key in pinnedKeys }
}
