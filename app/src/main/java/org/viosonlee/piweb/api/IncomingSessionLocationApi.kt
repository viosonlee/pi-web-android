package org.viosonlee.piweb.api

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject

private const val LOCATION_BYTES = 8 * 1024L

internal fun parseIncomingSessionLocation(json: JSONObject, expectedSession: String): IncomingSessionLocation? {
    fun id(name: String): String? = (json.opt(name) as? String)?.takeIf {
        it.isNotBlank() && it.length <= 512 && it != "." && it != ".." && !it.any(Char::isISOControl) &&
            Charsets.UTF_8.newEncoder().canEncode(it)
    }
    val session = id("sessionId")?.takeIf { it == expectedSession } ?: return null
    return IncomingSessionLocation(session, id("projectId") ?: return null, id("workspaceId") ?: return null)
}

/** Caller selected [defaultMachineId] from this gateway, never from an untrusted origin. */
internal suspend fun PiWebClient.locateIncomingSession(session: String): IncomingSessionLocation? =
    suspendCancellableCoroutine { continuation ->
        val call = newScopedReadCall("${machineSessionPath(defaultMachineId, session)}/location", "GET")
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(PiWebException("无法核对目标机器上的会话"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (it.code == 404) return@use null
                        if (!it.isSuccessful) throw PiWebException("无法核对目标会话（HTTP ${it.code}）")
                        val bytes = it.peekBody(LOCATION_BYTES + 1).bytes()
                        if (bytes.size > LOCATION_BYTES) throw PiWebException("会话位置响应超出限制")
                        parseIncomingSessionLocation(JSONObject(bytes.decodeToString(throwOnInvalidSequence = true)), session)
                            ?: throw PiWebException("会话位置响应与所选目标不符")
                    }
                }
                if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
            }
        })
    }
