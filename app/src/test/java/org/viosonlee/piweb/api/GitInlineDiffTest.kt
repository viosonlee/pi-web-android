package org.viosonlee.piweb.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitInlineDiffTest {
    private fun removed(text: String) = UnifiedGitLine(UnifiedGitLineKind.REMOVE, "-$text")
    private fun added(text: String) = UnifiedGitLine(UnifiedGitLineKind.ADD, "+$text")
    private fun changedText(line: UnifiedGitLine, ranges: List<GitInlineRange>?) =
        ranges.orEmpty().map { line.text.substring(it.start, it.endExclusive) }

    @Test fun exactGraphemeClustersStayWholeIncludingCombiningMarksAndEmoji() {
        val lines = listOf(removed("before e\u0301 👩‍🔬 after"), added("before e\u0300 👩‍🎨 after"))
        val changes = gitInlineChangedRanges(lines)
        assertEquals(listOf("e\u0301", "👩‍🔬"), changedText(lines[0], changes[0]))
        assertEquals(listOf("e\u0300", "👩‍🎨"), changedText(lines[1], changes[1]))
        assertTrue(changes.values.flatten().all { it.start >= 1 })
    }

    @Test fun equalBlocksArePositionalAndOneToManyUsesHighestSimilarity() {
        val lines = listOf(
            removed("language is Kotlin"), added("random content"), added("language is Koton"),
            UnifiedGitLine(UnifiedGitLineKind.CONTEXT, " context"),
            removed("x=1"), removed("y=2"), added("y=3"), added("x=4"),
        )
        val changes = gitInlineChangedRanges(lines)
        assertEquals(setOf(0, 2, 4, 5, 6, 7), changes.keys)
        assertEquals(listOf("x", "1"), changedText(lines[4], changes[4]))
        assertEquals(listOf("y", "3"), changedText(lines[6], changes[6]))
    }

    @Test fun strictQuarterBoundaryDoesNotPairSingleCandidateAndTiesKeepFirst() {
        val exactlyQuarter = listOf(removed("abcd"), added("aWXY"), added("none"))
        assertTrue(gitInlineChangedRanges(exactlyQuarter).isEmpty())
        val tied = listOf(removed("abc1"), added("abc2"), added("abc3"))
        assertEquals(setOf(0, 1), gitInlineChangedRanges(tied).keys)
        val mirror = listOf(removed("wrong"), removed("identifier old"), added("identifier new"))
        assertEquals(setOf(1, 2), gitInlineChangedRanges(mirror).keys)
    }

    @Test fun unequalMultiLineBlockUsesPositionalQuarterOrBetterRatherThanGlobalMatching() {
        val lines = listOf(removed("abcd"), removed("foo"), added("aXYZ"), added("bar"), added("foo"))
        val changes = gitInlineChangedRanges(lines)
        assertEquals(setOf(0, 2), changes.keys)
        assertEquals(listOf("bcd"), changedText(lines[0], changes[0]))
        assertEquals(listOf("XYZ"), changedText(lines[2], changes[2]))
    }

    @Test fun markerBreaksARunAndLargeBlockOrDissimilarLongLinesDoNotMark() {
        val marker = UnifiedGitLine(UnifiedGitLineKind.MARKER, "\\ No newline at end of file")
        assertTrue(gitInlineChangedRanges(listOf(removed("before"), marker, added("befare"))).isEmpty())
        val tooMany = List(11) { removed("same x") } + List(10) { added("same y") }
        assertTrue(gitInlineChangedRanges(tooMany).isEmpty())
        val dissimilar = listOf(removed("x".repeat(30)), added("y".repeat(30)))
        assertTrue(gitInlineChangedRanges(dissimilar).isEmpty())
        val overlong = listOf(removed("x".repeat(5_000) + "a"), added("x".repeat(5_000) + "b"))
        assertTrue(gitInlineChangedRanges(overlong).isEmpty())
    }

    @Test fun largeMatrixFallsBackToOneBoundedMiddleWithoutLosingCommonEnds() {
        val prefix = "p".repeat(220)
        val suffix = "s".repeat(45)
        val left = "x".repeat(270) + "tiny match" + "x".repeat(270)
        val right = "y".repeat(270) + "tiny match" + "y".repeat(270)
        val lines = listOf(removed(prefix + left + suffix), added(prefix + right + suffix))
        val changes = gitInlineChangedRanges(lines)
        assertEquals(listOf(left), changedText(lines[0], changes[0]))
        assertEquals(listOf(right), changedText(lines[1], changes[1]))
    }

    @Test fun noMarkupForIdenticalAndInsertionDoesNotInventARemoval() {
        assertTrue(gitInlineChangedRanges(listOf(removed("same"), added("same"))).isEmpty())
        val lines = listOf(removed("ac"), added("abc"))
        val changes = gitInlineChangedRanges(lines)
        assertEquals(mapOf(1 to listOf(GitInlineRange(2, 3))), changes)
    }
}
