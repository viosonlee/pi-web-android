package org.viosonlee.piweb.api

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

data class PrivateRecord(
    val requestId: String, val sessionId: String, val destination: String, val purpose: String, val status: String,
    val failure: String? = null,
) {
    internal val finished get() = status == "saved" || status == "failed" || status == "cancelled"
}

internal data class PrivateReply(
    val record: PrivateRecord, val active: Boolean, val delivered: Boolean, val unavailable: Boolean,
)

private fun record(data: JSONObject): PrivateRecord {
    fun field(name: String, limit: Int): String = requireNotNull(data.opt(name) as? String)
        .also { require(it.isNotBlank() && it.length <= limit && '\u0000' !in it) }
    val id = field("requestId",36)
    require(Regex("[a-f0-9-]{36}").matches(id))
    val state = field("status",20)
    require(state in listOf("waiting","writing","saved","cancelled","failed"))
    val failure = if (data.has("failure")) field("failure",32).also {
        require(it in listOf("exists","destination_changed","write_failed","write_uncertain"))
    } else null
    return PrivateRecord(id, field("sessionId",512), field("destination",4096), field("purpose",2000),state,failure)
}

internal fun privateRequest(message: JSONObject): PrivateRecord? {
    if (message.opt("toolName") != "request_private_input" || message.optBoolean("isError")) return null
    if (message.opt("role") != "toolResult" && message.opt("type") != "tool.end") return null
    val raw = message.optJSONObject("details")?.optJSONObject("privateInput") ?: return null
    return runCatching { record(raw) }.getOrNull()
}

internal suspend fun PiWebClient.privateInput(
    w: Workspace, session: SessionInfo, previous: PrivateRecord, operation: String, secret: String? = null,
): PrivateReply {
    require(w.path == session.cwd && previous.sessionId == session.id && !session.archived)
    val body = JSONObject().put("sessionId",session.id).put("requestId",previous.requestId)
    when (operation) {
        "submit" -> {
            require(previous.status == "waiting" && !secret.isNullOrEmpty() && secret.toByteArray().size <= 65536)
            body.put("confirmedDestination",previous.destination).put("secret",secret)
        }
        "cancel" -> require(previous.status == "waiting")
        "notify" -> require(previous.finished)
        "status" -> Unit
        else -> error("不支持此操作")
    }
    try {
        val reply = pairedRequest("private-input",operation,body,w)
        val updated = record(reply.getJSONObject("record"))
        require(updated.requestId == previous.requestId && updated.sessionId == previous.sessionId &&
            updated.destination == previous.destination)
        return PrivateReply(updated,reply.opt("active") == true,reply.opt("delivered") == true,reply.opt("unavailable") == true)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // The server or proxy may echo submitted content. Never expose its diagnostic or attach the cause.
        throw PiWebException("私密请求结果无法确认，请先检查状态。不会自动重发。")
    }
}
