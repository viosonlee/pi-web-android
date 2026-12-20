package org.viosonlee.piweb.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal data class IncomingSessionLocation(val session: String, val project: String, val workspace: String)

internal sealed interface IncomingSessionDiscovery {
    data class Found(val machine: String, val target: IncomingSessionLocation) : IncomingSessionDiscovery
    data class NotFound(val unchecked: List<String>) : IncomingSessionDiscovery
}

/** The caller supplies only server-confirmed machines from the same selected gateway. */
internal suspend fun discoverIncomingSession(
    target: IncomingSessionLink,
    configuredRemotes: List<String>,
    locate: suspend (String, String) -> IncomingSessionLocation?,
    timeoutMillis: Long = 10_000,
): IncomingSessionDiscovery = coroutineScope {
    val machines = (listOf("local") + configuredRemotes).distinct()
    val ordered = if (target.machine == null) machines else {
        if (target.machine !in machines) return@coroutineScope IncomingSessionDiscovery.NotFound(listOf(target.machine))
        listOf(target.machine)
    }
    if (target.project != null && target.workspace != null) {
        // Without a linked machine, the full upstream route addresses the local machine.
        return@coroutineScope IncomingSessionDiscovery.Found(target.machine ?: "local",
            IncomingSessionLocation(target.session, target.project, target.workspace))
    }
    // Start in priority order but allow in-flight lookups to overlap. A same-ID
    // result on a slower higher-priority machine must win over a remote duplicate.
    val slots = Semaphore(4)
    suspend fun query(machine: String): Pair<Boolean, IncomingSessionLocation?> = slots.withPermit {
        try {
            withTimeoutOrNull(timeoutMillis) {
                val hit = locate(machine, target.session)
                if (hit == null) true to null
                else if (hit.session == target.session && hit.project.isNotBlank() && hit.workspace.isNotBlank()) true to hit
                else false to null
            } ?: (false to null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false to null
        }
    }
    val calls = ordered.associateWith { machine -> async { query(machine) } }
    val unchecked = mutableListOf<String>()
    try {
        for ((machine, call) in calls) {
            val (verified, hit) = call.await()
            if (verified && hit != null) return@coroutineScope IncomingSessionDiscovery.Found(machine, hit)
            if (!verified) unchecked += machine
        }
    } finally {
        calls.values.forEach { it.cancel() }
    }
    IncomingSessionDiscovery.NotFound(unchecked)
}
