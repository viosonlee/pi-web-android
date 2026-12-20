package org.viosonlee.piweb.ui

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Bounded Android task state: same-address server records cannot share a resume hint. */
internal class NavigationTaskRegistry private constructor(
    private val owners: Map<UUID, Entry>,
) {
    private data class Entry(val activeMachine: String, val memory: MachineNavigationMemory)

    fun active(owner: UUID?): MachineNavigationSelection? {
        val entry = owners[owner] ?: return null
        return entry.memory.latest(owner, entry.activeMachine)
    }

    fun latest(owner: UUID?, machine: String): MachineNavigationSelection? =
        owners[owner]?.memory?.latest(owner, machine)

    fun remember(owner: UUID?, snapshot: MachineNavigationSelection): NavigationTaskRegistry {
        if (owner == null || !snapshot.valid) return this
        val memory = owners[owner]?.memory ?: MachineNavigationMemory.empty(owner) ?: return this
        val changed = memory.remember(owner, snapshot)
        if (changed.latest(owner, snapshot.machine) != snapshot) return this
        val items = LinkedHashMap(owners)
        items.remove(owner)
        items[owner] = Entry(snapshot.machine, changed)
        if (items.size > MAX_OWNERS) items.remove(items.keys.first())
        return NavigationTaskRegistry(items)
    }

    fun encode(): String {
        val rows = JSONArray()
        for ((owner, entry) in owners) rows.put(JSONObject().put("owner", owner.toString())
            .put("active", entry.activeMachine).put("memory", JSONObject(entry.memory.encode())))
        return JSONObject().put("version", 1).put("owners", rows).toString()
    }

    companion object {
        fun empty(): NavigationTaskRegistry = NavigationTaskRegistry(emptyMap())
        fun decode(value: String): NavigationTaskRegistry? {
            if (value.length > 56_000) return null
            val json = runCatching { JSONObject(value) }.getOrNull() ?: return null
            if (json.length() != 2 || json.opt("version") != 1) return null
            val rows = json.optJSONArray("owners") ?: return null
            if (rows.length() > MAX_OWNERS) return null
            val result = linkedMapOf<UUID, Entry>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i)?.takeIf { it.length() == 3 } ?: return null
                val rawOwner = row.opt("owner") as? String ?: return null
                val owner = runCatching { UUID.fromString(rawOwner) }.getOrNull()?.takeIf { it.toString() == rawOwner }
                    ?: return null
                val active = row.opt("active") as? String ?: return null
                val memory = row.optJSONObject("memory")?.let { MachineNavigationMemory.decode(it.toString(), owner) }
                    ?: return null
                if (memory.latest(owner, active) == null || result.put(owner, Entry(active, memory)) != null) return null
            }
            return NavigationTaskRegistry(result)
        }
    }
}

private const val MAX_OWNERS = 4
