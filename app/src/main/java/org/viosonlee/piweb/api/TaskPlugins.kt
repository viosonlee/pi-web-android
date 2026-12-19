package org.viosonlee.piweb.api

import org.json.JSONObject

internal suspend fun PiWebClient.activePlugin(id: String): JSONObject {
    val prefix = if (defaultMachineId == LOCAL_MACHINE_ID) "" else "${machineApiPath(defaultMachineId)}/"
    val items = JSONObject(rawRequest("GET", "${prefix}pi-web-plugins/manifest.json")).getJSONArray("plugins")
    return (0 until items.length()).mapNotNull(items::optJSONObject).singleOrNull { it.opt("id") == id }
        ?: throw PiWebException("当前机器未启用 $id 插件")
}

/** Only built-in native adapters can select an operation. No URLs come from plugin payloads. */
internal suspend fun PiWebClient.pairedRequest(
    id: String, operation: String, input: JSONObject, workspace: Workspace? = null,
): JSONObject {
    require(Regex("[a-z0-9.-]+").matches(id) && Regex("[a-z][a-z0-9.-]*").matches(operation))
    val entry = activePlugin(id)
    val revision = entry.opt("backendRevision") as? String
    require(!revision.isNullOrBlank() && entry.optInt("pairedRequestVersion") == 1) { "插件后端不可用" }
    val machine = defaultMachineId
    val body = JSONObject().put("input", input).put("revision", revision)
    val path = if (workspace == null) {
        body.put("scope", "machine")
        val root = if (machine == LOCAL_MACHINE_ID) "api" else machineApiPath(machine)
        "$root/paired-plugin-backends/$id"
    } else {
        body.put("scope", "workspace").put("projectId", workspace.projectId).put("workspaceId", workspace.id)
        machineTerminalPath(machine, id, workspace.projectId, workspace.id)
    }
    return JSONObject(rawRequest("POST", "$path/$operation", body, oneShot = true))
}

internal data class WorkspaceTask(
    val id: String, val title: String, val command: String, val description: String?, val group: String?, val confirm: Boolean,
)

internal fun parseTasks(text: String): List<WorkspaceTask> {
    val config = JSONObject(text)
    require(config.opt("version") == 1) { "tasks.json 需要 version 1" }
    val items = config.getJSONArray("tasks")
    val seen = mutableSetOf<String>()
    return List(items.length()) { index ->
        val row = items.getJSONObject(index)
        fun field(name: String): String = (row.opt(name) as? String)?.takeIf { it.isNotBlank() }
            ?: throw PiWebException("第 ${index+1} 项的 $name 无效")
        val id = field("id")
        require(Regex("[a-z][a-z0-9.-]*").matches(id) && seen.add(id)) { "任务 ID 无效或重复" }
        require(!row.has("confirm") || row.opt("confirm") is Boolean) { "confirm 必须为布尔值" }
        WorkspaceTask(id, field("title"), field("command"), if (row.has("description")) field("description") else null,
            if (row.has("group")) field("group") else null, row.optBoolean("confirm"))
    }
}

internal suspend fun PiWebClient.workspaceTasks(w: Workspace): List<WorkspaceTask> {
    activePlugin("workspace-tasks")
    val file = readFile(w.projectId, w.id, ".pi-web/tasks.json")
    require(!file.binary && !file.truncated && file.path == ".pi-web/tasks.json") { "任务文件不是完整文本" }
    return parseTasks(file.content)
}

internal data class TaskRun(val id: String, val terminal: String, val status: String, val task: String, val title: String)

internal class TaskRunner(private val client: PiWebClient, private val w: Workspace) {
    private val api = TerminalApi(client, w.projectId, w.id)
    private fun metadata() = JSONObject().put("pi.plugin", "workspace-tasks")
    private fun parse(run: JSONObject): TaskRun {
        require(run.opt("projectId") == w.projectId && run.opt("workspaceId") == w.id &&
            run.optString("scope","workspace") == "workspace")
        val meta = run.getJSONObject("metadata")
        require(meta.opt("pi.plugin") == "workspace-tasks")
        val terminal = run.getString("terminalId")
        require(terminal.isNotBlank())
        return TaskRun(run.getString("id"), terminal, run.getString("status"), meta.getString("task.id"), run.getString("title"))
    }
    suspend fun history(): List<TaskRun> {
        val rows = api.listRuns(JSONObject().put("metadata", metadata()))
        return (0 until rows.length()).map { parse(rows.getJSONObject(it)) }
    }
    suspend fun run(task: WorkspaceTask): TaskRun {
        check(client.workspaceTasks(w).singleOrNull { it.id == task.id } == task) { "任务配置已改变，请刷新后重新核对" }
        val response = api.runTask(JSONObject().put("origin", "workspace-tasks").put("dismissible", true).put("command", task.command)
            .put("title", task.title).put("metadata", metadata().put("task.id", task.id)))
        return parse(response).also { require(it.task == task.id) }
    }
}

internal data class ScheduleFilter(
    val history: Boolean = false, val task: String? = null, val scope: String = "全部",
    val from: String = "", val through: String = "", val status: String = "",
)
internal data class SchedulePage(val offset: Int = 0, val snapshot: Long? = null)
internal data class ScheduledConversationRef(
    val machineId: String,
    val projectId: String,
    val workspaceId: String,
    val sessionId: String,
)
internal data class ResolvedScheduledConversation(
    val project: Project, val workspace: Workspace, val session: SessionInfo,
)
internal data class ScheduleItem(
    val id: String, val title: String, val description: String, val conversation: ScheduledConversationRef? = null,
)

internal suspend fun PiWebClient.resolveScheduledConversation(ref: ScheduledConversationRef): ResolvedScheduledConversation? =
    resolveScopedConversation(ref, expectedCwd = null)

/** Resolve a stored target against current records before entering a workspace or session. */
internal suspend fun PiWebClient.resolveScopedConversation(
    ref: ScheduledConversationRef, expectedCwd: String?,
): ResolvedScheduledConversation? {
    if (ref.machineId != defaultMachineId ||
        listOf(ref.projectId, ref.workspaceId, ref.sessionId).any(String::isBlank)) return null
    val project = projects().singleOrNull { it.id == ref.projectId } ?: return null
    val workspace = workspaces(project.id, requireIdentity = true).singleOrNull {
        it.id == ref.workspaceId && it.projectId == project.id && it.path.isNotBlank() &&
            (expectedCwd == null || it.path == expectedCwd)
    } ?: return null
    val session = sessions(workspace.path).singleOrNull {
        it.id == ref.sessionId && it.cwd == workspace.path
    } ?: return null
    return ResolvedScheduledConversation(project, workspace, session)
}

private fun scheduledConversation(machineId: String, taskId: String, run: JSONObject?): ScheduledConversationRef? {
    fun JSONObject.nonBlankString(field: String) = (opt(field) as? String)?.takeIf(String::isNotBlank)
    val execution = run ?: return null
    val sessionId = execution.nonBlankString("sessionId") ?: return null
    // Both overview and history use the immutable target stored in the execution.
    val task = execution.optJSONObject("task") ?: return null
    if (task.nonBlankString("id") != taskId) return null
    val project = task.nonBlankString("projectId") ?: return null
    val workspace = task.nonBlankString("workspaceId") ?: return null
    return ScheduledConversationRef(machineId, project, workspace, sessionId)
}

internal suspend fun PiWebClient.schedule(w: Workspace, filter: ScheduleFilter, page: SchedulePage):
    Pair<List<ScheduleItem>, SchedulePage?> {
    val query = JSONObject()
    if (filter.history) {
        query.put("offset", page.offset).put("limit", 20).put("snapshot", page.snapshot)
        if (filter.task != null) query.put("taskId", filter.task)
        else {
            if (filter.scope != "全部") query.put("projectId", w.projectId)
            if (filter.scope == "当前工作区") query.put("workspaceId", w.id)
        }
        fun midnight(day: String, plus: Long) = java.time.LocalDate.parse(day).plusDays(plus)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toString()
        require(filter.from.isEmpty() || filter.through.isEmpty() || filter.from <= filter.through) { "起始日不能晚于结束日" }
        if (filter.from.isNotEmpty()) query.put("from", midnight(filter.from, 0))
        if (filter.through.isNotEmpty()) query.put("before", midnight(filter.through, 1))
        if (filter.status.isNotEmpty()) query.put("status", filter.status)
    }
    val result = pairedRequest("scheduled-tasks", if (filter.history) "history" else "overview", query)
    val rows = result.getJSONArray(if (filter.history) "executions" else "tasks")
    val parsed = (0 until rows.length()).mapNotNull { index ->
        val row = rows.getJSONObject(index)
        val task = if (filter.history) row.getJSONObject("task") else row
        val project = task.getString("projectId")
        val workspace = task.getString("workspaceId")
        if (filter.task != null && filter.task != task.getString("id")) return@mapNotNull null
        if (filter.task == null && filter.scope != "全部" && project != w.projectId) return@mapNotNull null
        if (filter.task == null && filter.scope == "当前工作区" && workspace != w.id) return@mapNotNull null
        val schedule = task.getJSONObject("schedule")
        val whenText = when (schedule.getString("kind")) {
            "once" -> schedule.getString("at")
            "cron" -> schedule.getString("expression")
            else -> throw PiWebException("无法识别计划类型")
        }
        val run = if (filter.history) row else task.optJSONObject("latestExecution")
        val summary = buildList {
            add("$project / $workspace")
            add("$whenText · ${task.getString("timezone")}")
            if (task.getBoolean("archived")) add("已归档")
            else if (task.getBoolean("paused")) add("暂停中")
            else if (!filter.history && !task.isNull("nextDue")) add("下一次 · ${task.getString("nextDue")}")
            if (run != null) {
                add("${run.getString("status")} · ${run.getString("trigger")} · ${run.getString("createdAt")}")
                (run.opt("dispatchError") as? String)?.let { add(it) }
                run.optJSONObject("latestReport")?.getString("summary")?.let { add(it) }
                run.optJSONArray("notices")?.let { items -> repeat(items.length()) { add(items.getString(it)) } }
            }
            (task.opt("model") as? String)?.let { add(it) }
            (task.opt("thinkingLevel") as? String)?.let { add(it) }
        }
        ScheduleItem(row.getString("id"), task.getString("name"), summary.joinToString("\n"),
            scheduledConversation(defaultMachineId, task.getString("id"), run))
    }
    val next = if (!filter.history || result.isNull("nextOffset")) null else {
        val offset = result.getInt("nextOffset")
        require(offset > page.offset)
        SchedulePage(offset, (result.opt("snapshot") as? Number)?.toLong() ?: page.snapshot)
    }
    return parsed to next
}
