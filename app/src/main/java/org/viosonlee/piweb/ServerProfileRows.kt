package org.viosonlee.piweb

internal data class StoredServerRows(val credentials: List<String>, val selectedCredential: String?)

/** The selected row is an actual member of the current list, not an address lookup. */
internal fun <Row : Any> prepareServerRows(
    rows: List<Row>,
    selected: Row?,
    encode: (Row) -> String,
): StoredServerRows {
    val selectedIndex = if (selected == null) null else {
        val matches = rows.indices.filter { rows[it] === selected }
        check(matches.size == 1) { "Selected server row is not unique" }
        matches.single()
    }
    val credentials = rows.map(encode)
    return StoredServerRows(credentials, selectedIndex?.let(credentials::get))
}

/** Keep the selected record after removal, never substitute another record with the same address. */
internal fun <Row : Any> retainSelectedServerRow(rows: List<Row>, selected: Row?): Row? =
    rows.singleOrNull { it === selected }
