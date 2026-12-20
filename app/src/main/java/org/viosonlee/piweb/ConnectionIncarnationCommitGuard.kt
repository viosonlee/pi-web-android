package org.viosonlee.piweb

import java.util.UUID

internal const val UNBOUND_INCARNATION_MARKER = "unbound-v1"

/** One instance per settings repository process. Never infer absence from a bad value. */
internal class ConnectionIncarnationCommitGuard {
    private val lock = Any()
    private val quarantined = mutableSetOf<UUID>()

    fun marker(present: Boolean, raw: Any?): String? = synchronized(lock) {
        if (!present) return@synchronized null
        val id = (raw as? String)?.let(::canonicalIncarnation)
        if (id == null || id in quarantined) UNBOUND_INCARNATION_MARKER else id.toString()
    }

    /**
     * Preferences may expose candidate values in memory even after a failed disk
     * commit. Those values aren't authority for a bookmark, even on Activity recreation.
     */
    fun commit(minted: Set<UUID>, saveAtomically: () -> Boolean): Boolean = synchronized(lock) {
        if (minted.any { canonicalIncarnation(it.toString()) == null || it in quarantined }) {
            return@synchronized false
        }
        quarantined += minted
        val saved = try {
            saveAtomically()
        } catch (_: Exception) {
            false
        }
        if (saved) quarantined.removeAll(minted)
        saved
    }
}
