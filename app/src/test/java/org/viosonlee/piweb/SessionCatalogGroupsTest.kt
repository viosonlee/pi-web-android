package org.viosonlee.piweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.viosonlee.piweb.api.CatalogSession
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.ui.agentChildCounts
import org.viosonlee.piweb.ui.agentParentTitles
import org.viosonlee.piweb.ui.visibleCatalogRows

class SessionCatalogGroupsTest {
    private fun row(id: String, path: String, parent: String? = null, agent: Boolean = false) =
        CatalogSession(
            SessionInfo(id, "/work", null, "", "", 0, "", false,
                path = path, parentSessionPath = parent, agentSubsession = agent),
            persisted = true, agentSubsession = agent, parentSessionPath = parent,
        )

    @Test fun onlyVerifiedAgentChildrenAreCollapsed() {
        val parent = row("parent", "/work/parent")
        val child = row("child", "/work/child", "/work/parent", agent = true)
        val orphan = row("orphan", "/work/orphan", "/work/missing", agent = true)
        val userChild = row("user", "/work/user", "/work/parent")
        val rows = listOf(parent, child, orphan, userChild)

        assertEquals(listOf("parent", "orphan", "user"), visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("parent", "child", "orphan", "user"),
            visibleCatalogRows(rows, setOf(parent.key)).map { it.info.id })
        assertEquals(mapOf(parent.key to 1), agentChildCounts(rows))
        assertEquals("parent", agentParentTitles(rows)[child.key])
    }

    @Test fun expandedChildrenAppearImmediatelyAfterTheirOwnerEvenWhenServerOrderDiffers() {
        val parent = row("parent", "/work/parent")
        val other = row("other", "/work/other")
        val child = row("child", "/work/child", "/work/parent", agent = true)
        val rows = listOf(child, other, parent)

        assertEquals(listOf("other", "parent", "child"),
            visibleCatalogRows(rows, setOf(parent.key)).map { it.info.id })
        assertEquals("parent", agentParentTitles(rows)[child.key])
    }

    @Test fun duplicateParentPathDoesNotCreateAHiddenOrAmbiguousGroup() {
        val first = row("first", "/work/parent")
        val second = row("second", "/work/parent/")
        val child = row("child", "/work/child", "/work/parent", agent = true)
        val rows = listOf(first, second, child)

        assertTrue(visibleCatalogRows(rows, setOf(first.key, second.key)).map { it.info.id }.contains("child"))
        assertTrue(agentChildCounts(rows).isEmpty())
    }
}
