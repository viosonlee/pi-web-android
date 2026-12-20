package org.viosonlee.piweb

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ConnectionIncarnationCommitGuardTest {
    private val existing = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
    private val new = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")

    @Test fun malformedPresentMetadataIsNeverLegacyAbsence() {
        val guard = ConnectionIncarnationCommitGuard()
        assertNull(guard.marker(false, null))
        assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, null))
        assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, 123))
        assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, existing.toString().uppercase()))
        assertEquals(existing.toString(), guard.marker(true, existing.toString()))
    }

    @Test fun failedCommitQuarantinesMemoryExposedCandidateButKeepsOldIdentity() {
        val guard = ConnectionIncarnationCommitGuard()
        var memory: String? = null
        assertFalse(guard.commit(setOf(new)) { memory = new.toString(); false })
        assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, memory))
        assertEquals(existing.toString(), guard.marker(true, existing.toString()))
        var retried = false
        assertFalse(guard.commit(setOf(new)) { retried = true; true })
        assertFalse(retried)
    }

    @Test fun successfulCommitPublishesOnlyAtTheEnd() {
        val guard = ConnectionIncarnationCommitGuard()
        assertTrue(guard.commit(setOf(new)) {
            assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, new.toString()))
            true
        })
        assertEquals(new.toString(), guard.marker(true, new.toString()))
    }

    @Test fun throwingCommitAlsoQuarantinesTheCandidate() {
        val guard = ConnectionIncarnationCommitGuard()
        assertFalse(guard.commit(setOf(new)) { throw IllegalStateException("fixture failure") })
        assertEquals(UNBOUND_INCARNATION_MARKER, guard.marker(true, new.toString()))
    }
}
