package org.viosonlee.piweb

import org.junit.Assert.*
import org.junit.Test

class ServerProfileRowsTest {
    private data class Row(val address: String, val label: String)

    @Test
    fun eachSavedRowKeepsItsOwnValueEvenWhenTheAddressMatches() {
        val first = Row("https://gateway.example/", "first")
        val second = Row(first.address, "second")
        val rows = listOf(first, second)
        val stored = prepareServerRows(rows, first) { "stored-${it.label}" }
        assertEquals(listOf("stored-first", "stored-second"), stored.credentials)
        assertEquals("stored-first", stored.selectedCredential)
        val other = prepareServerRows(rows, second) { "stored-${it.label}" }
        assertEquals("stored-second", other.selectedCredential)
        assertNull(prepareServerRows(rows, null) { "stored" }.selectedCredential)
    }

    @Test
    fun missingOrAmbiguousSelectionFailsBeforeEncodingAnyRow() {
        val first = Row("https://gateway.example/", "first")
        var encodes = 0
        fun encode(row: Row) = row.label.also { encodes++ }
        assertTrue(runCatching { prepareServerRows(listOf(first), first.copy(), ::encode) }.isFailure)
        assertTrue(runCatching { prepareServerRows(listOf(first, first), first, ::encode) }.isFailure)
        assertEquals(0, encodes)
    }
    @Test
    fun removalOfAnUnrelatedRowKeepsTheActualSelection() {
        val first = Row("https://gateway.example/", "first")
        val active = Row(first.address, "active")
        val unrelated = Row("https://other.example/", "unrelated")
        val retained = listOf(first, active, unrelated).filter { it.address != unrelated.address }
        assertSame(active, retainSelectedServerRow(retained, active))
        assertNull(retainSelectedServerRow(listOf(first), active))
        assertNull(retainSelectedServerRow(listOf(active, active), active))
    }
}
