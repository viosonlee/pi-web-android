package org.viosonlee.piweb

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectOrderingTest {
    @Test fun malformedPreferencesAreSafeAndInvalidIdsAreIgnored() {
        assertEquals(emptyList<String>(), parseProjectOrder("broken"))
        assertEquals(listOf("a"), parseProjectOrder("""[null,2,"","a","a"]"""))
    }

    @Test fun savedOrderIsAppliedAndNewProjectsAppend() {
        assertEquals(listOf("b", "a", "c"), orderedProjectIds(listOf("a", "b", "c"), listOf("b", "missing", "a")))
    }

    @Test fun moveReordersOnlyTheRequestedProjectAndRoundTripsStorage() {
        val ids = listOf("a", "b", "c")
        val moved = moveProjectId(ids, "c", 0)
        assertEquals(listOf("c", "a", "b"), moved)
        assertEquals(moved, parseProjectOrder(encodeProjectOrder(moved)))
        assertEquals(ids, moveProjectId(ids, "missing", 1))
    }
}
