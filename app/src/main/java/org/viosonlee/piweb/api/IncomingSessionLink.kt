package org.viosonlee.piweb.api

import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal data class IncomingSessionLink(
    val machine: String?, val project: String?, val workspace: String?, val session: String,
)

/** Parse only a conversation link for the exact already-selected gateway; do not fetch its URL. */
internal fun incomingSessionLink(approvedBase: String, pasted: String): IncomingSessionLink? {
    val input = pasted.trim()
    if (input.isEmpty() || input.length > 8_192 || input.any { it.isISOControl() }) return null
    val registered = runCatching { URI(approvedBase) }.getOrNull() ?: return null
    val link = runCatching { URI(URI(input).toASCIIString()) }.getOrNull() ?: return null
    fun eligible(uri: URI): Boolean = (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
        !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null && uri.port in -1..65_535
    fun port(uri: URI): Int = if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
    if (!eligible(registered) || !eligible(link) || registered.rawQuery != null ||
        !registered.scheme.equals(link.scheme, true) || !registered.host.equals(link.host, true) ||
        port(registered) != port(link) ||
        registered.rawPath.trimEnd('/') != link.rawPath.trimEnd('/')) return null

    val parameters = mutableMapOf<String, String>()
    val query = link.rawQuery ?: return null
    for (part in query.split('&')) {
        val pair = part.split('=', limit = 2)
        if (pair.size != 2 || pair[0] !in setOf("machine", "project", "workspace", "session", "view")) return null
        val value = decodeIncomingFormValue(pair[1]) ?: return null
        if (value.isBlank() || value == "." || value == ".." || value.length > 512 || value.any(Char::isISOControl) ||
            parameters.put(pair[0], value) != null) return null
    }
    val session = parameters["session"]?.takeUnless { it.startsWith("creating:") } ?: return null
    if (parameters["view"]?.let { it != "chat" } == true) return null
    val project = parameters["project"]
    val workspace = parameters["workspace"]
    if ((project == null) != (workspace == null)) return null
    return IncomingSessionLink(parameters["machine"], project, workspace, session)
}

private fun decodeIncomingFormValue(raw: String): String? {
    val bytes = ByteArrayOutputStream()
    var i = 0
    while (i < raw.length) {
        val c = raw[i++]
        when {
            c == '%' -> {
                if (i + 1 >= raw.length) return null
                val a = raw[i++].digitToIntOrNull(16) ?: return null
                val b = raw[i++].digitToIntOrNull(16) ?: return null
                bytes.write((a shl 4) or b)
            }
            c == '+' -> bytes.write(32)
            c.code in 33..126 -> bytes.write(c.code)
            else -> return null
        }
    }
    return runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }.getOrNull()
}
