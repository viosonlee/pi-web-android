package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineCodeHighlighterInputTest {
    @Test fun codeAndHintsAreOnlyEscapedStringData() {
        val source = "a\"'\\\n\r\u2028🐈"
        val call = makeHighlightCall(source, "  kt example ", "/work/private/example.kt")!!
        assertEquals(
            """piWebHighlightSpans("\u0061\u0022\u0027\u005c\u000a\u000d\u2028\ud83d\udc08","\u006b\u0074","\u0065\u0078\u0061\u006d\u0070\u006c\u0065\u002e\u006b\u0074")""",
            call,
        )
        assertFalse(call.contains("/work"))
        assertFalse(call.contains(source))
    }

    @Test fun emptyOversizedOrUnlabelledSourcesStayRaw() {
        assertNull(makeHighlightCall("", "kotlin", null))
        assertNull(makeHighlightCall("x".repeat(MAX_HIGHLIGHT_SOURCE_UNITS + 1), "kotlin", null))
        assertNull(makeHighlightCall("val x = 1", null, "README"))
    }
}
