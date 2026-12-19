package org.viosonlee.piweb.api

import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.UnifiedGitLineKind.*

class UnifiedGitDiffTest {
    @Test fun numbersFollowEachHunkAndDoNotMistakeHeadersForChanges() {
        val diff = listOf(
            "diff --git a/main b/main", "index aa..bb 100644", "--- a/main", "+++ b/main",
            "@@ -10,3 +20,3 @@ context header", " context", "---- removed", "++++ added", " keep",
            "@@ -42 +53 @@", "-last", "+replacement",
            "diff --git a/other b/other", "--- a/other", "+++ b/other",
        ).joinToString("\r\n", postfix = "\r\n")
        val preview = unifiedGitPreview(diff, serverTruncated = false)
        assertFalse(preview.truncated)
        assertEquals(2, preview.lineNumberDigits)
        assertEquals(listOf(META, META, META, META, HUNK, CONTEXT, REMOVE, ADD, CONTEXT, HUNK, REMOVE, ADD, META, META, META),
            preview.lines.map { it.kind })
        assertEquals(UnifiedGitLine(CONTEXT, " context", 10, 20), preview.lines[5])
        assertEquals(UnifiedGitLine(REMOVE, "---- removed", 11, null), preview.lines[6])
        assertEquals(UnifiedGitLine(ADD, "++++ added", null, 21), preview.lines[7])
        assertEquals(UnifiedGitLine(CONTEXT, " keep", 12, 22), preview.lines[8])
        assertEquals(UnifiedGitLine(REMOVE, "-last", 42, null), preview.lines[10])
        assertEquals(UnifiedGitLine(ADD, "+replacement", null, 53), preview.lines[11])
        assertEquals("--- a/other", preview.lines[13].text)
    }

    @Test fun emptySidesDoNotGetNumbersAndMarkersDoNotAdvanceCounters() {
        val marker = "\\ No newline at end of file"
        val diff = listOf(
            "@@ -0,0 +1,2 @@", "+new", marker, "+last",
            "@@ -7,2 +0,0 @@", "-first", marker, "-last", marker,
            "@@ -99,0 +99,0 @@", "Binary files a.bin and b.bin differ",
        ).joinToString("\n")
        val lines = unifiedGitPreview(diff, false).lines
        assertEquals(listOf(HUNK, ADD, MARKER, ADD, HUNK, REMOVE, MARKER, REMOVE, MARKER, HUNK, META), lines.map { it.kind })
        assertEquals(listOf(null, 1L, null, 2L, null, null, null, null, null, null, null), lines.map { it.newNumber })
        assertEquals(listOf(null, null, null, null, null, 7L, null, 8L, null, null, null), lines.map { it.oldNumber })
        assertEquals(marker, lines[8].text)
    }

    @Test fun displayBoundsRetainNumberingAndDoNotInventTrailingRows() {
        val serverPartial = unifiedGitPreview("@@ -50,2 +50,2 @@\n first\n-last\n+par", true)
        assertTrue(serverPartial.truncated)
        assertEquals(UnifiedGitLine(ADD, "+par", null, 51), serverPartial.lines.last())
        assertFalse(unifiedGitPreview("a\n\n", false, maxLines = 2).truncated)
        assertEquals(listOf("a", ""), unifiedGitPreview("a\n\n", false).lines.map { it.text })
        assertTrue(unifiedGitPreview("a\nb\nc", false, maxLines = 2).truncated)
        assertEquals(emptyList<UnifiedGitLine>(), unifiedGitPreview("", false).lines)

        val longOriginal = "@@ -0,0 +1,2 @@\n+🙂abcdef\n+next"
        val shortened = unifiedGitPreview(longOriginal, false, maxLineLength = 2)
        assertTrue(shortened.truncated)
        assertEquals(UnifiedGitLine(ADD, "+…", null, 1), shortened.lines[1])
        assertEquals(2L, shortened.lines[2].newNumber)
        assertTrue(longOriginal.contains("+🙂abcdef"))
    }

    @Test fun malformedOrOverflowingRangesAreNotCarriedIntoMetadata() {
        val lines = unifiedGitPreview("@@ -9223372036854775807,2 +1,2 @@\n+not-a-change\n@@ -1 +2 @@\n-before\n+after\n--- another file", false).lines
        assertEquals(listOf(META, META, HUNK, REMOVE, ADD, META), lines.map { it.kind })
    }
}
