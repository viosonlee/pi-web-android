package org.viosonlee.piweb.api

import org.json.JSONObject

/** The sole browser-public session metadata namespace consumed by Android. */
internal class RelaySessionIdentity private constructor(
    val packetPath: String,
    val relayName: String,
    val leg: String,
) {
    companion object {
        private const val NAMESPACE = "@jmfederico/pi-relay"
        private val legPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")
        private val drivePrefix = Regex("^[A-Za-z]:")

        fun fromMetadata(metadata: JSONObject?): RelaySessionIdentity? {
            val value = metadata?.optJSONObject(NAMESPACE) ?: return null
            val version = value.opt("version") as? Number ?: return null
            if (version.toDouble() != 1.0) return null
            val path = value.opt("packetPath") as? String ?: return null
            val name = value.opt("relayName") as? String ?: return null
            val leg = value.opt("leg") as? String ?: return null
            if (path.length !in 1..4096 || path.any { it == '\\' || it.code in 0..31 || it.code == 127 }) return null
            val parts = path.split('/')
            // Files accepts configured absolute paths. A session label is workspace-relative only.
            if (parts.first() == "~" || drivePrefix.containsMatchIn(parts.first())) return null
            if (parts.any { it.isEmpty() || it == "." || it == ".." || it != it.trim { c -> c.isWhitespace() || c == '\uFEFF' } }) return null
            if (name != parts.last() || !legPattern.matches(leg)) return null
            return RelaySessionIdentity(path, name, leg)
        }
    }
}
