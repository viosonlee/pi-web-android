package org.viosonlee.piweb.api

import org.junit.Assert.*
import org.junit.Test

class IncomingSessionLinkTest {
    private val gateway = "https://alpha.example/pi"
    @Test fun roundTripsTheExactNativeCopyAndSupportsAnAgentLinkWithOnlyTheSession() {
        val copied = checkNotNull(sessionBrowserLink(gateway, "远端 + a", "c∕d & 8"))
        assertEquals(IncomingSessionLink("远端 + a", null, null, "c∕d & 8"), incomingSessionLink(gateway, copied))
        assertEquals(IncomingSessionLink(null, null, null, "s"),
            incomingSessionLink(gateway, "https://ALPHA.example:443/pi?session=s"))
        assertEquals(IncomingSessionLink("far", "a", "b", "s"),
            incomingSessionLink(gateway, "$gateway/?machine=far&project=a&workspace=b&session=s&view=chat"))
    }

    @Test fun onlyTheAlreadySelectedOriginAndMountAreEligible() {
        for (url in listOf("http://alpha.example/pi", "https://alpha.example/external", "https://alpha.example/pi/../pi",
            "https://alpha.example:434/pi", "https://alpha.example.evil/pi", "https://user@alpha.example/pi",
            "https://alpha.example/pi%2f", "file:///pi")) {
            assertNull(url, incomingSessionLink(gateway, "$url?session=s"))
        }
    }

    @Test fun rejectsAmbiguousUnsupportedOrIllFormedTargets() {
        for (query in listOf("session=s&session=other", "session=s&machine=a&machine=b", "session=%F0%80%80%80",
            "session=s%00", "session=%E2%9B", "session=creating%3As", "session=s&workspace=w",
            "session=s&tool=terminal", "session=s&view=files", "session=s&cookie=secret", "session=s#other",
            "session=s&%6Dachine=remote", "session=s&machine", "session=++++", "machine=m")) {
            assertNull(query, incomingSessionLink(gateway, "$gateway?$query"))
        }
    }
}
