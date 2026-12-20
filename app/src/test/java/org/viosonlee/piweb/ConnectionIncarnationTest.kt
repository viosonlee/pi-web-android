package org.viosonlee.piweb

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ConnectionIncarnationTest {
    private val fresh = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
    private val other = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")
    private fun row(gateway: String = "https://gateway.example/", usable: Boolean = true, marker: String? = null) =
        IncarnationBinding(gateway, usable, marker)

    @Test fun exactLegacyAliasSharesOneFreshId() {
        var allocations = 0
        val x = planIncarnationMigration(listOf(row()), row(), true) { allocations++; fresh }
        assertEquals(IncarnationMigration(listOf(fresh), fresh), x)
        assertEquals(1, allocations)
    }

    @Test fun matchingPersistedAliasKeepsIdWithoutAllocating() {
        val s = row(marker = fresh.toString())
        assertEquals(IncarnationMigration(listOf(fresh), fresh), planIncarnationMigration(listOf(s), s, true) { error("unexpected") })
    }

    @Test fun unequalOrAmbiguousCurrentRecordCannotBorrowAnotherId() {
        val s = row(marker = fresh.toString())
        assertEquals(IncarnationMigration(listOf(null), null), planIncarnationMigration(listOf(s), s, false))
        assertEquals(IncarnationMigration(listOf(null, null), null), planIncarnationMigration(listOf(s, row()), s, true))
        assertEquals(IncarnationMigration(listOf(null), null), planIncarnationMigration(listOf(s), row(), true))
        assertEquals(IncarnationMigration(listOf(null), null), planIncarnationMigration(listOf(s), row(marker = other.toString()), true))
    }

    @Test fun ambiguousAndCorruptNoncurrentRowsAreNotBound() {
        val a = row(marker = fresh.toString())
        val b = row(gateway = "https://another.example/", marker = fresh.toString())
        val c = row(gateway = "https://third.example/", marker = "broken")
        assertEquals(listOf(null, null, null), planIncarnationMigration(listOf(a, b, c), null, false).rows)
        assertEquals(listOf(null), planIncarnationMigration(listOf(row(usable = false)), null, false).rows)
    }

    @Test fun currentOnlyLegacyProfileGetsAnIdWithoutInventingAListRow() {
        assertEquals(IncarnationMigration(emptyList(), fresh), planIncarnationMigration(emptyList(), row(), false) { fresh })
    }
}
