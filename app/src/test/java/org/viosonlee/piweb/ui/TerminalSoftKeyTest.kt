package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSoftKeyTest {
    private data class Fixture(val id: String, val label: String, val normal: String)

    private val upstream = listOf(
        Fixture("escape", "Esc", "1b"), Fixture("tab", "Tab", "09"),
        Fixture("ctrl-c", "Ctrl+C", "03"), Fixture("ctrl-d", "Ctrl+D", "04"),
        Fixture("ctrl-z", "Ctrl+Z", "1a"), Fixture("ctrl-l", "Ctrl+L", "0c"),
        Fixture("ctrl-r", "Ctrl+R", "12"), Fixture("ctrl-u", "Ctrl+U", "15"),
        Fixture("ctrl-w", "Ctrl+W", "17"),
        Fixture("arrow-left", "←", "1b5b44"), Fixture("arrow-up", "↑", "1b5b41"),
        Fixture("arrow-down", "↓", "1b5b42"), Fixture("arrow-right", "→", "1b5b43"),
        Fixture("home", "Home", "1b5b48"), Fixture("end", "End", "1b5b46"),
        Fixture("page-up", "PgUp", "1b5b357e"), Fixture("page-down", "PgDn", "1b5b367e"),
        Fixture("delete", "Del", "1b5b337e"), Fixture("backspace", "⌫", "7f"),
        Fixture("meta-backward-word", "M-B", "1b62"), Fixture("meta-forward-word", "M-F", "1b66"),
    )

    @Test fun matchesTheFixedUpstreamBarOrderAndWireBytes() {
        assertEquals(upstream, TerminalSoftKey.entries.map { Fixture(it.id, it.label, it.sequence().hex()) })
    }

    @Test fun applicationCursorModeChangesOnlyDirectionsAndEndpoints() {
        val expected = mapOf(
            "arrow-left" to "1b4f44", "arrow-up" to "1b4f41",
            "arrow-down" to "1b4f42", "arrow-right" to "1b4f43",
            "home" to "1b4f48", "end" to "1b4f46",
        )
        upstream.zip(TerminalSoftKey.entries).forEach { (fixture, key) ->
            assertEquals(key.id, expected[fixture.id] ?: fixture.normal, key.sequence(true).hex())
        }
    }

    private fun String.hex() = encodeToByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
