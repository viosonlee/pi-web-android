package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.viosonlee.piweb.ui.MarkdownSourceBlock.Fence
import org.viosonlee.piweb.ui.MarkdownSourceBlock.Prose

class MarkdownSourceBlocksTest {
    @Test fun retainsLanguageAndExactSourceCharacters() {
        assertEquals(
            listOf(Prose("before"), Fence("kotlin", "  val x = \"猫\"\t\r\n\r\n", true), Prose("after")),
            parseMarkdownSourceBlocks("before\r\n``` kotlin title=out\r\n  val x = \"猫\"\t\r\n\r\n\r\n```\r\nafter"),
        )
    }

    @Test fun supportsTildesAndLongerClosingRunWithOptionalIndentAndWhitespace() {
        assertEquals(
            listOf(Fence("Mermaid", "graph TD\nA-->B", true), Prose("tail")),
            parseMarkdownSourceBlocks("   ~~~Mermaid info\ngraph TD\nA-->B\n  ~~~~~ \t\ntail"),
        )
    }

    @Test fun onlySameMarkerSufficientLengthAndWhitespaceSuffixCloses() {
        val body = "~~~\n```\n````rust\n    ````\n````  suffix"
        assertEquals(
            listOf(Fence("js", body, true), Prose("done")),
            parseMarkdownSourceBlocks("````js\n$body\n````\ndone"),
        )
    }

    @Test fun incompleteStreamIsRawAndTextRemainsExact() {
        val partialBody = "graph TD\r\nA --> B\r\n"
        val incomplete = parseMarkdownSourceBlocks("```mermaid\r\n$partialBody").single() as Fence
        assertFalse(incomplete.closed)
        assertEquals(partialBody, incomplete.source)
        val completed = parseMarkdownSourceBlocks("```mermaid\r\n$partialBody```").single()
        assertEquals(Fence("mermaid", "graph TD\r\nA --> B", true), completed)
    }

    @Test fun invalidOpeningStaysProseAndEmptyFenceConsumesOnlyItsLines() {
        assertEquals(
            listOf(Prose("    ```xml"), Prose("```this`is`not`info"), Fence(null, "", true), Prose("next")),
            parseMarkdownSourceBlocks("    ```xml\r```this`is`not`info\r~~~\r~~~\rnext"),
        )
    }

    @Test fun consecutiveBlocksAndEmptyUnfinishedBody() {
        assertEquals(
            listOf(Fence(null, "one", true), Fence("py", "two", true), Fence("sh", "", false)),
            parseMarkdownSourceBlocks("```\none\n```\n~~~py\ntwo\n~~~\n```sh"),
        )
    }
}
