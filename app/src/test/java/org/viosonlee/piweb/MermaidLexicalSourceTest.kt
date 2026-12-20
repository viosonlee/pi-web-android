package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class MermaidLexicalSourceTest {
    private fun signature(text: String) = scanMermaidSource(text).map {
        text.substring(it.from, it.to) to it.kind.name.lowercase()
    }
    @Test fun flowchartLabelsRemainProseWhileTheArrowsAndStructureAreStyled() {
        val source = "flowchart LR\nsubgraph Group\nA[graph --> 42]-->B{end?}\nB -.->|class LR| C((Done))\nend"
        assertEquals(listOf("flowchart" to "keyword", "LR" to "literal", "subgraph" to "keyword",
            "[graph --> 42]" to "string", "-->" to "operator", "{end?}" to "string",
            "-.->" to "operator", "|class LR|" to "string", "((Done))" to "string", "end" to "keyword"), signature(source))
    }

    @Test fun sequenceMessagesDoNotBecomeSyntaxAndCrLfOffsetsStayInUtf16() {
        val source = "sequenceDiagram\r\nA->>B: 😀 end --> 12\r\nNote over B: loop LR"
        val actual = scanMermaidSource(source)
        assertEquals(listOf("sequenceDiagram" to "keyword", "->>" to "operator", ":" to "punctuation",
            " 😀 end --> 12" to "string", "Note" to "keyword", "over" to "keyword",
            ":" to "punctuation", " loop LR" to "string"), signature(source))
        assertTrue(actual.zipWithNext().all { (a,b) -> a.to <= b.from })
        assertEquals(source.indexOf(':'), actual[2].from)
    }

    @Test fun commentsDirectivesAndUnfinishedInputDoNotChangeOrHideLaterSource() {
        assertEquals(listOf("flowchart" to "keyword", "TD" to "literal", "[unfinished end -->" to "string",
            "-->" to "operator", "\"unterminated" to "string", "%%{init:" to "meta"),
            signature("flowchart TD\nA[unfinished end -->\nB-->C\n\"unterminated\n%%{init:"))
        assertTrue(scanMermaidSource("unrecognized words 😀").isEmpty())
        var checks = 0
        assertThrows(CancellationException::class.java) {
            scanMermaidSource("flowchart TD\nA[" + "x".repeat(5000) + "]") {
                if (++checks == 100) throw CancellationException("cancelled")
            }
        }
        assertEquals(100, checks)
    }
    @Test fun longHyphenatedNodeNamesKeepANormalOperatorAndFollowingDirection() {
        val source = "flowchart TD\n" + "segment-".repeat(10_000) + "node-->LR"
        val tokens = scanMermaidSource(source)
        assertEquals(listOf("flowchart", "TD", "-->", "LR"), tokens.map { source.substring(it.from, it.to) })
    }
    @Test fun denseValidSourceCannotCreateUnboundedStyleSpans() {
        val source = "sequenceDiagram\n" + "A->>B: hello\n".repeat(6_000)
        val tokens = scanMermaidSource(source)
        assertEquals(MAX_HIGHLIGHT_SPANS, tokens.size)
        assertTrue(tokens.last().to < source.length)
    }
}
