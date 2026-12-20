package org.viosonlee.piweb.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionBrowserLinksTest {
    @Test fun preservesNestedMountAndFormEncodesOnlyMachineAndSession() {
        assertEquals(
            "https://example.invalid/pi%20web/home/?machine=far+%2B+%26+%E9%9B%AA&session=id%2F%25%2B+2&view=chat",
            sessionBrowserLink("https://example.invalid/pi%20web/home/", "far + & 雪", "id/%+ 2"),
        )
        assertEquals(
            "http://192.0.2.1:8080/?machine=local&session=normal&view=chat",
            sessionBrowserLink("http://192.0.2.1:8080", LOCAL_MACHINE_ID, "normal"),
        )
    }

    @Test fun refusesBasesWithCredentialsOrExistingRoutingAndDoesNotInventARoute() {
        val invalid = listOf(
            "https://user:password@example.invalid/ui",
            "https://@example.invalid/ui",
            "https://example.invalid/ui?token=example",
            "https://example.invalid/ui?",
            "https://example.invalid/ui#secret",
            "https://example.invalid/ui#",
            "file:///ui",
            "//example.invalid/ui",
            "https://",
            "https://example.invalid:65536/",
        )
        invalid.forEach { assertNull(sessionBrowserLink(it, LOCAL_MACHINE_ID, "id")) }
    }

    @Test fun onlyArchivedOrPersistedRowsReceiveALinkFromTheirExistingClient() {
        val client = PiWebClient(
            ServerProfile("fixture", "https://example.invalid/mount", "pi_auth=private"),
        ).forMachine("selected remote")
        fun row(id: String, archived: Boolean = false, persisted: Boolean = true) =
            CatalogSession(SessionInfo(id, "/private/path", "duplicate title", "", "", 0, "", archived), persisted, false, null)
        val expected = "https://example.invalid/mount/?machine=selected+remote&session=id&view=chat"
        assertEquals(expected, client.sessionBrowserLink(row("id")))
        assertEquals(expected, client.sessionBrowserLink(row("id", archived = true, persisted = false)))
        assertNull(client.sessionBrowserLink(row("id", persisted = false)))
        assertNull(client.sessionBrowserLink(row("creating:local")))
        assertNull(client.sessionBrowserLink(row("  ")))
        assertNull(client.sessionBrowserLink(row("a".repeat(513))))
    }
}
