package org.viosonlee.piweb.ui

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class NavigationLanding { Sessions, Chat, Files, Terminal, Git }

internal data class MachineNavigationSelection(
    val machine: String,
    val project: String,
    val workspace: String,
    val landing: NavigationLanding,
    val session: String? = null,
    val terminal: String? = null,
    val files: RememberedFileLocation? = null,
    val git: RememberedGitChange? = null,
) {
    internal val valid: Boolean
        get() = validNavigationId(machine) && validNavigationId(project) && validNavigationId(workspace) &&
            (if (landing == NavigationLanding.Chat) session?.let {
                validNavigationId(it) && !it.startsWith("creating:")
            } == true else session == null) &&
            (terminal == null || (landing == NavigationLanding.Terminal && validNavigationId(terminal))) &&
            (files == null || (landing == NavigationLanding.Files &&
                rememberedFileLocation(files.directory, files.preview) == files)) &&
            (git == null || (landing == NavigationLanding.Git && validRememberedGitPath(git.path)))
}

/** Task-scoped value for saved instance state. It does not select a server or authorize remote I/O. */
internal class MachineNavigationMemory private constructor(
    private val owner: UUID,
    private val selection: Map<String, MachineNavigationSelection>,
) {
    fun latest(currentOwner: UUID?, machine: String): MachineNavigationSelection? =
        if (owner == currentOwner) selection[machine] else null

    fun remember(currentOwner: UUID?, item: MachineNavigationSelection): MachineNavigationMemory {
        if (currentOwner != owner || !item.valid) return this
        val next = LinkedHashMap(selection)
        next.remove(item.machine)
        next[item.machine] = item
        if (next.size > MAX_REMEMBERED_MACHINES) next.remove(next.keys.first())
        val saved = MachineNavigationMemory(owner, next)
        return if (saved.encode().length <= MAX_NAVIGATION_STATE) saved else this
    }

    fun forget(currentOwner: UUID?, machine: String): MachineNavigationMemory {
        if (currentOwner != owner || machine !in selection) return this
        return MachineNavigationMemory(owner, selection - machine)
    }

    fun encode(): String {
        val rows = JSONArray()
        for (item in selection.values) {
            rows.put(JSONObject().put("machine", item.machine).put("project", item.project)
                .put("workspace", item.workspace).put("landing", item.landing.name)
                .apply {
                    if (item.session != null) put("session", item.session)
                    if (item.terminal != null) put("terminal", item.terminal)
                    if (item.files != null) put("files", JSONObject().put("directory", item.files.directory)
                        .apply { if (item.files.preview != null) put("preview", item.files.preview) })
                    if (item.git != null) put("gitDiff", item.git.path)
                })
        }
        return JSONObject().put("version", 1).put("connection", owner.toString()).put("rows", rows).toString()
    }

    companion object {
        fun empty(currentOwner: UUID?): MachineNavigationMemory? =
            currentOwner?.takeIf { it.version() == 4 && it.variant() == 2 }?.let { MachineNavigationMemory(it, emptyMap()) }

        fun decode(saved: String, currentOwner: UUID?): MachineNavigationMemory? {
            val known = empty(currentOwner) ?: return null
            if (saved.length > MAX_NAVIGATION_STATE) return null
            val top = runCatching { JSONObject(saved) }.getOrNull() ?: return null
            if (top.length() != 3 || top.opt("version") != 1 || top.opt("connection") != known.owner.toString()) return null
            val rows = top.optJSONArray("rows") ?: return null
            if (rows.length() > MAX_REMEMBERED_MACHINES) return null
            val next = linkedMapOf<String, MachineNavigationSelection>()
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: return null
                val machine = r.opt("machine") as? String ?: return null
                val project = r.opt("project") as? String ?: return null
                val workspace = r.opt("workspace") as? String ?: return null
                val kind = r.opt("landing") as? String ?: return null
                val page = NavigationLanding.entries.singleOrNull { it.name == kind } ?: return null
                val session = if (r.has("session")) r.opt("session") as? String ?: return null else null
                val terminal = if (r.has("terminal")) r.opt("terminal") as? String ?: return null else null
                val files = if (r.has("files")) {
                    val file = r.optJSONObject("files") ?: return null
                    val directory = file.opt("directory") as? String ?: return null
                    val preview = if (file.has("preview")) file.opt("preview") as? String ?: return null else null
                    if (file.length() != (if (preview == null) 1 else 2)) return null
                    rememberedFileLocation(directory, preview) ?: return null
                } else null
                val git = if (r.has("gitDiff")) {
                    val path = r.opt("gitDiff") as? String ?: return null
                    RememberedGitChange(path)
                } else null
                val required = 4 + (if (session != null) 1 else 0) + (if (terminal != null) 1 else 0) +
                    (if (files != null) 1 else 0) + (if (git != null) 1 else 0)
                if (r.length() != required) return null
                val item = MachineNavigationSelection(machine, project, workspace, page, session, terminal, files, git)
                if (!item.valid || next.put(machine, item) != null) return null
            }
            return MachineNavigationMemory(known.owner, next)
        }
    }
}

private const val MAX_REMEMBERED_MACHINES = 12
private const val MAX_NAVIGATION_STATE = 12_000
private fun validNavigationId(value: String): Boolean =
    value.isNotBlank() && value.length <= 512 && value != "." && value != ".." &&
        !value.any(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(value)
