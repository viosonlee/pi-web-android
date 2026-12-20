package org.viosonlee.piweb.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IncomingSessionDiscoveryTest {
    private val short = IncomingSessionLink(null, null, null, "s")
    private fun hit(project: String = "p", session: String = "s") = IncomingSessionLocation(session, project, "w")

    @Test fun localWinsEvenIfRemoteReturnsBeforeItAndOutstandingRemoteStops() = runBlocking {
        val releaseLocal = CompletableDeferred<Unit>()
        val earlyReturn = CompletableDeferred<Unit>()
        val remoteWait = CompletableDeferred<Unit>()
        val remoteCancelled = CompletableDeferred<Unit>()
        val lookup = async {
            discoverIncomingSession(short, listOf("earlier-return", "late"), { machine, _ ->
                when (machine) {
                    "local" -> { releaseLocal.await(); hit(project = "local-project") }
                    "earlier-return" -> { earlyReturn.complete(Unit); hit(project = "remote-project") }
                    else -> { remoteWait.complete(Unit); try { awaitCancellation() } finally { remoteCancelled.complete(Unit) } }
                }
            })
        }
        earlyReturn.await()
        remoteWait.await()
        assertFalse(lookup.isCompleted)
        releaseLocal.complete(Unit)
        assertEquals(IncomingSessionDiscovery.Found("local", hit("local-project")), lookup.await())
        assertTrue(remoteCancelled.isCompleted)
    }

    @Test fun aRemoteSpecifiedInLinkDoesNotTouchDifferentMachines() = runBlocking {
        val attempted = mutableListOf<String>()
        val target = short.copy(machine = "r")
        assertEquals(IncomingSessionDiscovery.Found("r", hit()),
            discoverIncomingSession(target, listOf("r", "another"), { machine, _ -> attempted += machine; hit() }))
        assertEquals(listOf("r"), attempted)
        assertEquals(IncomingSessionDiscovery.NotFound(listOf("r")),
            discoverIncomingSession(target, listOf("another"), { _, _ -> error("unexpected call") }))
    }

    @Test fun notFoundDistinguishesUnavailableAndRejectsAnotherSessionFromAValidMachine() = runBlocking {
        assertEquals(IncomingSessionDiscovery.NotFound(listOf("broken", "wrong")),
            discoverIncomingSession(short, listOf("broken", "wrong"), { machine, _ ->
                when (machine) {
                    "local" -> null
                    "broken" -> error("offline")
                    else -> hit(session = "someone-else")
                }
            }))
    }
}
