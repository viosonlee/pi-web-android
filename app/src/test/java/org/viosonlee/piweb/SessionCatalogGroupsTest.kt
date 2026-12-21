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

    @Test fun twoNodeCycleMembersRemainIndependentRoots() {
        val a = row("a", "/work/a", "/work/b", agent = true)
        val b = row("b", "/work/b", "/work/a", agent = true)
        val rows = listOf(b, a)

        assertEquals(listOf("b", "a"), visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("b", "a"),
            visibleCatalogRows(rows, setOf(a.key, b.key)).map { it.info.id })
        assertTrue(agentChildCounts(rows).isEmpty())
        assertTrue(agentParentTitles(rows).isEmpty())
    }

    @Test fun multiNodeCycleMembersRemainIndependentRoots() {
        val a = row("a", "/work/a", "/work/b", agent = true)
        val b = row("b", "/work/b", "/work/c", agent = true)
        val c = row("c", "/work/c", "/work/a", agent = true)
        val rows = listOf(c, a, b)

        assertEquals(listOf("c", "a", "b"), visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("c", "a", "b"),
            visibleCatalogRows(rows, setOf(a.key, b.key, c.key)).map { it.info.id })
        assertTrue(agentChildCounts(rows).isEmpty())
        assertTrue(agentParentTitles(rows).isEmpty())
    }

    @Test fun cycleDescendantsKeepTheirSafeCollapsibleOwnership() {
        val a = row("a", "/work/a", "/work/b", agent = true)
        val b = row("b", "/work/b", "/work/a", agent = true)
        val childA = row("child-a", "/work/child-a", "/work/a", agent = true)
        val childB = row("child-b", "/work/child-b", "/work/b", agent = true)
        val grandchild = row("grandchild", "/work/grandchild", "/work/child-a", agent = true)
        // Start cycle detection from a descendant, not a cycle member.
        val rows = listOf(grandchild, childA, b, childB, a)

        assertEquals(listOf("b", "a"), visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("b", "a"),
            visibleCatalogRows(rows, setOf(childA.key)).map { it.info.id })
        assertEquals(listOf("b", "child-b", "a"),
            visibleCatalogRows(rows, setOf(b.key)).map { it.info.id })
        assertEquals(listOf("b", "a", "child-a"),
            visibleCatalogRows(rows, setOf(a.key)).map { it.info.id })
        assertEquals(listOf("b", "a", "child-a", "grandchild"),
            visibleCatalogRows(rows, setOf(a.key, childA.key)).map { it.info.id })
        assertEquals(listOf("b", "child-b", "a", "child-a", "grandchild"),
            visibleCatalogRows(rows, setOf(a.key, b.key, childA.key)).map { it.info.id })
        assertEquals(mapOf(a.key to 1, b.key to 1, childA.key to 1), agentChildCounts(rows))
        assertEquals(mapOf(childA.key to "a", childB.key to "b", grandchild.key to "child-a"),
            agentParentTitles(rows))
    }

    @Test fun normalNestedGroupsDoNotAppendHiddenChildrenAsRoots() {
        val parent = row("parent", "/work/parent")
        val child = row("child", "/work/child", "/work/parent", agent = true)
        val grandchild = row("grandchild", "/work/grandchild", "/work/child", agent = true)
        val other = row("other", "/work/other")
        val rows = listOf(grandchild, child, other, parent)

        assertEquals(listOf("other", "parent"), visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("other", "parent"),
            visibleCatalogRows(rows, setOf(child.key)).map { it.info.id })
        assertEquals(listOf("other", "parent", "child"),
            visibleCatalogRows(rows, setOf(parent.key)).map { it.info.id })
        assertEquals(listOf("other", "parent", "child", "grandchild"),
            visibleCatalogRows(rows, setOf(parent.key, child.key)).map { it.info.id })
        assertEquals(mapOf(parent.key to 1, child.key to 1), agentChildCounts(rows))
        assertEquals(mapOf(child.key to "parent", grandchild.key to "child"), agentParentTitles(rows))
    }

    @Test fun normalGroupsStayCollapsedAlongsideCycleRoots() {
        val a = row("a", "/work/a", "/work/b", agent = true)
        val b = row("b", "/work/b", "/work/a", agent = true)
        val parent = row("parent", "/work/parent")
        val child = row("child", "/work/child", "/work/parent", agent = true)
        val rows = listOf(child, b, parent, a)

        assertEquals(listOf("b", "parent", "a"),
            visibleCatalogRows(rows, emptySet()).map { it.info.id })
        assertEquals(listOf("b", "parent", "a"),
            visibleCatalogRows(rows, setOf(a.key, b.key)).map { it.info.id })
        assertEquals(listOf("b", "parent", "child", "a"),
            visibleCatalogRows(rows, setOf(parent.key)).map { it.info.id })
        assertEquals(mapOf(parent.key to 1), agentChildCounts(rows))
        assertEquals(mapOf(child.key to "parent"), agentParentTitles(rows))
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
