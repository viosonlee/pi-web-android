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

    @Test fun unequalHeightCardsDoNotSwapBackAfterLayoutOrTinyContinuedMoves() {
        val initial = listOf("short", "tall")
        // Height 60 / 180: the tall card's center moves from 150 to 90 after the swap.
        val moved = reorderDraggedProject(initial, "short", 160f, 1f,
            mapOf("short" to 30f, "tall" to 150f), 8f)
        assertEquals(listOf("tall", "short"), moved)
        repeat(4) {
            assertEquals(moved, reorderDraggedProject(moved, "short", 161f + it, 1f,
                mapOf("tall" to 90f, "short" to 210f), 8f))
        }
        // A deliberate upward reversal must cross the other card plus the dead zone.
        assertEquals(moved, reorderDraggedProject(moved, "short", 85f, -1f,
            mapOf("tall" to 90f, "short" to 210f), 8f))
        assertEquals(initial, reorderDraggedProject(moved, "short", 80f, -1f,
            mapOf("tall" to 90f, "short" to 210f), 8f))
    }

    @Test fun pendingLayoutIsProjectedForAnotherMoveAndImmediateRelease() {
        val oldLayout = listOf(ProjectDragCard("a", 30f, 60f), ProjectDragCard("b", 162f, 180f),
            ProjectDragCard("c", 294f, 60f), ProjectDragCard("d", 366f, 60f))
        val initial = oldLayout.map { it.id }
        val movedOnce = reorderDraggedProject(initial, "a", 180f, 1f,
            projectDragCenters(initial, oldLayout, 12f), 8f)
        assertEquals(listOf("b", "a", "c", "d"), movedOnce)
        // A second move before layout/recomposition must still cross c and persist the final slot.
        val projected = projectDragCenters(movedOnce, oldLayout, 12f)
        assertEquals(mapOf("b" to 90f, "a" to 222f, "c" to 294f, "d" to 366f), projected)
        val movedTwice = reorderDraggedProject(movedOnce, "a", 315f, 1f, projected, 8f)
        assertEquals(listOf("b", "c", "a", "d"), movedTwice)
        assertEquals(movedTwice, parseProjectOrder(encodeProjectOrder(movedTwice)))
        // A single event can cross several visible cards as well.
        assertEquals(movedTwice, reorderDraggedProject(initial, "a", 315f, 1f,
            projectDragCenters(initial, oldLayout, 12f), 8f))
        val reversedCenters = projectDragCenters(movedTwice, oldLayout, 12f)
        assertEquals(initial, reorderDraggedProject(movedTwice, "a", 20f, -1f, reversedCenters, 8f))
        assertEquals(emptyMap<String, Float>(), projectDragCenters(initial, emptyList(), 12f))
    }

    @Test fun pendingOrderUsesFullCardCentersEvenWhenTheFirstCardIsPartlyClipped() {
        // a has top -120 and height 180, so its full center is -30 (not visible center 30).
        val cards = listOf(ProjectDragCard("a", -30f, 180f), ProjectDragCard("b", 102f, 60f),
            ProjectDragCard("c", 174f, 60f))
        assertEquals(mapOf("b" to -90f, "a" to 42f, "c" to 174f),
            projectDragCenters(listOf("b", "a", "c"), cards, 12f))
    }

    @Test fun draggingUsesOnlyVisibleBoundariesInTheTravelDirection() {
        val ids = listOf("a", "b", "c")
        val centers = mapOf("a" to 30f, "b" to 100f, "c" to 170f)
        assertEquals(ids, reorderDraggedProject(ids, "a", 107f, 1f, centers, 8f))
        assertEquals(listOf("b", "c", "a"), reorderDraggedProject(ids, "a", 180f, 1f, centers, 8f))
        assertEquals(ids, reorderDraggedProject(ids, "a", 180f, -1f, centers, 8f))
        assertEquals(ids, reorderDraggedProject(ids, "a", 180f, 0f, centers, 8f))
        assertEquals(ids, reorderDraggedProject(ids, "a", 180f, 1f, mapOf("a" to 30f), 8f))
        assertEquals(ids, reorderDraggedProject(ids, "missing", 180f, 1f, centers, 8f))
    }

    @Test fun moveReordersOnlyTheRequestedProjectAndRoundTripsStorage() {
        val ids = listOf("a", "b", "c")
        val moved = moveProjectId(ids, "c", 0)
        assertEquals(listOf("c", "a", "b"), moved)
        assertEquals(moved, parseProjectOrder(encodeProjectOrder(moved)))
        assertEquals(ids, moveProjectId(ids, "missing", 1))
    }
}
