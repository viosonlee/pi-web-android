package org.viosonlee.piweb.ui

import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NavigationTaskRegistryTest {
    private val one = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
    private val two = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")
    private fun selection(machine: String, session: String) =
        MachineNavigationSelection(machine, "p", "w", NavigationLanding.Chat, session)

    @Test fun registryPreservesOneActiveDestinationPerExactProfile() {
        val a = selection("local", "a")
        val b = selection("far", "b")
        val c = selection("local", "c")
        val written = NavigationTaskRegistry.empty().remember(one, a).remember(two, c).remember(one, b)
        val loaded = checkNotNull(NavigationTaskRegistry.decode(written.encode()))
        assertEquals(b, loaded.active(one))
        assertEquals(a, loaded.latest(one, "local"))
        assertEquals(c, loaded.active(two))
        assertNull(loaded.latest(two, "far"))
        assertNull(loaded.active(null))
    }

    @Test fun malformedOwnerCannotAdoptAnotherProfilesEmbeddedNavigation() {
        val doc = JSONObject(NavigationTaskRegistry.empty().remember(one, selection("far", "a")).encode())
        doc.getJSONArray("owners").getJSONObject(0).put("owner", two.toString())
        assertNull(NavigationTaskRegistry.decode(doc.toString()))
    }
}
