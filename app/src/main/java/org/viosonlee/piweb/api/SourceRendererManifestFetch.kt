package org.viosonlee.piweb.api

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject
import org.json.JSONTokener

private const val SOURCE_RENDERER_MANIFEST = "pi-web-plugins/manifest.json"
private const val SOURCE_RENDERER_MANIFEST_LIMIT = 512L * 1024

/**
 * Inspect only the authenticated manifests for this gateway and selected machine. Availability
 * describes declarations, not browser activation; no module URLs or script payloads are requested.
 * Results are not cached here and must not be reused for a different client or machine.
 */
internal suspend fun PiWebClient.sourceRendererAvailability(): Map<SourceRenderer, SourceRendererEligibility> = coroutineScope {
    val selectedMachineId = defaultMachineId
    val selectedRoute = if (selectedMachineId == LOCAL_MACHINE_ID) null else {
        runCatching { "${machineApiPath(selectedMachineId)}/$SOURCE_RENDERER_MANIFEST" }.getOrNull()
    }
    val gateway = async { requestRendererManifest(LOCAL_MACHINE_ID, SOURCE_RENDERER_MANIFEST) }
    val selected = selectedRoute?.let { route -> async { requestRendererManifest(selectedMachineId, route) } }
    val gatewayManifest = gateway.await()
    val selectedManifest = selected?.await()
    SourceRenderer.entries.associateWith { kind ->
        resolveSourceRenderer(kind, selectedMachineId, gatewayManifest, selectedManifest)
    }
}

private suspend fun PiWebClient.requestRendererManifest(
    machineId: String,
    route: String,
): SourceRendererManifest? = suspendCancellableCoroutine { continuation ->
    val call = newScopedReadCall(route, "GET").also { it.timeout().timeout(5, TimeUnit.SECONDS) }
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.success(null))
        }

        override fun onResponse(call: Call, response: Response) {
            val parsed = runCatching {
                response.use {
                    if (!it.isSuccessful) return@use null
                    val bytes = it.peekBody(SOURCE_RENDERER_MANIFEST_LIMIT + 1).bytes()
                    if (bytes.size > SOURCE_RENDERER_MANIFEST_LIMIT) return@use null
                    val jsonText = bytes.decodeToString(throwOnInvalidSequence = true)
                    if ('\u0000' in jsonText) return@use null
                    val reader = JSONTokener(jsonText)
                    val root = reader.nextValue() as? JSONObject ?: return@use null
                    if (reader.nextClean() != '\u0000') return@use null
                    parseSourceRendererManifest(machineId, root)
                }
            }.getOrNull()
            continuation.resumeWith(Result.success(parsed))
        }
    })
}
