package org.viosonlee.piweb.api

import java.net.URI
import java.net.URLEncoder

/** Pinned Web sessionLinkUrl: keep the app mount path, then form-encode scoped query values. */
internal fun sessionBrowserLink(baseUrl: String, machineId: String, sessionId: String): String? {
    if (machineId.isBlank() || machineId.length > 512 || machineId.any { it.isISOControl() } ||
        sessionId.isBlank() || sessionId.length > 512 || sessionId.any { it.isISOControl() } ||
        sessionId.startsWith("creating:") ||
        !Charsets.UTF_8.newEncoder().canEncode(machineId) || !Charsets.UTF_8.newEncoder().canEncode(sessionId)
    ) return null

    val base = runCatching { URI(baseUrl) }.getOrNull() ?: return null
    if (base.scheme?.lowercase() !in setOf("http", "https") || base.host.isNullOrEmpty() ||
        base.port !in -1..65535 || base.rawUserInfo != null || base.rawQuery != null || base.rawFragment != null
    ) return null

    val prefix = base.toASCIIString().trimEnd('/') + "/"
    return prefix + "?machine=${formValue(machineId)}&session=${formValue(sessionId)}&view=chat"
}

private fun formValue(value: String): String = URLEncoder.encode(value, "UTF-8")
