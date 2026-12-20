package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyntaxStyleResultTest {
    @Test fun keepsNativeOffsetsAcrossEmojiAndCrlfWithoutReturningSource() {
        val source = "val 🐈\r\n7"
        assertEquals(listOf(
            SyntaxStyleSpan(0, 3, SyntaxStyleKind.KEYWORD),
            SyntaxStyleSpan(4, 6, SyntaxStyleKind.VARIABLE),
            SyntaxStyleSpan(8, 9, SyntaxStyleKind.NUMBER),
        ), decodeSyntaxStyles(source, """ [[0,3,"keyword"], [4,6,"variable"], [8,9,"number"]] """ + "\r\n"))
        assertEquals(emptyList<SyntaxStyleSpan>(), decodeSyntaxStyles(source, "[ ]"))
    }

    @Test fun rejectsWholeResultForInvalidOrOverlappingRanges() {
        val invalid = listOf(
            """[[0,5,"keyword"],[4,6,"number"]]""", """[[3,4,"number"],[1,2,"keyword"]]""",
            """[[2,2,"comment"]]""", """[[0,7,"comment"]]""", """[[-1,2,"number"]]""",
            """[[0,1,"keyword"],[1,2,"unknown"]]""", """[[0,2,"number",0]]""",
        )
        invalid.forEach { assertNull(it, decodeSyntaxStyles("123456", it)) }
        assertNull(decodeSyntaxStyles("🐈", """[[0,1,"comment"]]"""))
        assertNull(decodeSyntaxStyles("🐈", """[[1,2,"comment"]]"""))
    }

    @Test fun acceptsOnlyActualUnambiguousJsonIntegersAndAllowlistedKinds() {
        val malformed = listOf(
            "null", "{}", """[["0",1,"type"]]""", """[[0,1.0,"type"]]""", """[[0,1e0,"type"]]""",
            """[[00,1,"type"]]""", """[[0,1,'type']]""", """[[false,1,"type"]]""", """[[0,1,"TypE"]]""",
            """[[0,1,"ty\u0070e"]]""", """[[0,1,"type"],]""", "[] trailing", "[\u00a0]",
            """[[0,9999999999999999999999999,"type"]]""",
        )
        malformed.forEach { assertNull(it, decodeSyntaxStyles("val", it)) }
    }

    @Test fun inputPayloadAndSpanCountsAreBounded() {
        val maxSource = "x".repeat(MAX_HIGHLIGHT_SOURCE_UNITS)
        assertEquals(listOf(SyntaxStyleSpan(99_999, 100_000, SyntaxStyleKind.TYPE)),
            decodeSyntaxStyles(maxSource, """[[99999,100000,"type"]]"""))
        assertNull(decodeSyntaxStyles(maxSource + "x", "[]"))
        assertNull(decodeSyntaxStyles("", " ".repeat(MAX_HIGHLIGHT_PAYLOAD_UNITS) + "[]"))
        val tooMany = (0..MAX_HIGHLIGHT_SPANS).joinToString(",", "[", "]") { """[$it,${it + 1},"type"]""" }
        assertNull(decodeSyntaxStyles("x".repeat(MAX_HIGHLIGHT_SPANS + 1), tooMany))
    }
}
