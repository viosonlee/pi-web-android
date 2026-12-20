package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** バッチおよび未読操作では ID と cwd の組を使う。 */
internal data class CatalogSessionKey(val id: String, val cwd: String) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("cwd", cwd)
}

internal data class CatalogSession(
    val info: SessionInfo,
    val persisted: Boolean,
    val agentSubsession: Boolean,
    val parentSessionPath: String?,
    val relay: RelaySessionIdentity? = null,
) {
    val key get() = CatalogSessionKey(info.id, info.cwd)
    val canArchive get() = persisted && !info.archived
    val canMarkUnread get() = canArchive && !agentSubsession
    val canPin get() = !info.archived && parentSessionPath == null
}

internal enum class CatalogBulkAction(
    val route: String,
    val flag: String,
    val successfulIdsKey: String,
) {
    ARCHIVE("archive", "archived", "archivedSessionIds"),
    DELETE_ARCHIVED("delete-archived", "deleted", "deletedSessionIds"),
}

internal data class CatalogBulkFailure(val sessionId: String, val error: String)
internal data class CatalogBulkResult(val succeededIds: Set<String>, val failures: List<CatalogBulkFailure>)

internal data class CatalogPins(val ids: List<String>, val revision: Long) {
    /** 他ワークスペースや表示されないセッションのピンを勝手に落とさない。 */
    fun toggle(id: String): CatalogPins = copy(ids = if (id in ids) ids - id else ids + id)

    fun move(id: String, direction: Int): CatalogPins {
        require(direction == -1 || direction == 1)
        val from = ids.indexOf(id)
        if (from < 0) return this
        val to = from + direction
        if (to !in ids.indices) return this
        val reordered = ids.toMutableList()
        val value = reordered.removeAt(from)
        reordered.add(to, value)
        return copy(ids = reordered)
    }

    fun toJson(): JSONObject = JSONObject().put("ids", JSONArray(ids)).put("revision", revision)
}

internal data class CatalogUnread(
    val catalogId: String,
    val revision: Long,
    val completionOrders: Map<CatalogSessionKey, Long>,
) {
    fun acknowledgement(key: CatalogSessionKey): JSONObject? = completionOrders[key]?.let { order ->
        JSONObject().put("cwd", key.cwd).put("catalogId", catalogId).put("throughCompletionOrder", order)
    }
}

internal fun parseCatalogSession(json: JSONObject): CatalogSession = CatalogSession(
    PiWebClient.parseSessionInfo(json),
    json.opt("persisted") == true,
    json.opt("agentSubsession") == true,
    (json.opt("parentSessionPath") as? String)?.takeIf(String::isNotBlank),
    RelaySessionIdentity.fromMetadata(json.optJSONObject("metadata")),
)

internal fun catalogBulkPayload(targets: List<CatalogSessionKey>): JSONObject {
    require(targets.isNotEmpty() && targets.all { it.id.isNotBlank() && it.cwd.isNotBlank() })
    return JSONObject().put("sessions", JSONArray(targets.distinct().map(CatalogSessionKey::toJson)))
}

internal fun parseCatalogBulkResult(action: CatalogBulkAction, result: JSONObject): CatalogBulkResult {
    require(result.opt(action.flag) == true) { "服务器未确认批量操作" }
    val ids = result.getJSONArray(action.successfulIdsKey)
    val failures = result.getJSONArray("failures")
    return CatalogBulkResult(
        (0 until ids.length()).mapTo(linkedSetOf()) { ids.getString(it) },
        (0 until failures.length()).map { index ->
            val row = failures.getJSONObject(index)
            CatalogBulkFailure(row.getString("sessionId"), row.getString("error"))
        },
    )
}

internal fun parseCatalogPins(result: JSONObject): CatalogPins {
    val ids = result.getJSONArray("ids")
    val values = (0 until ids.length()).map(ids::getString)
    require(values.all(String::isNotBlank) && values.distinct().size == values.size)
    return CatalogPins(values, result.strictCatalogOrder("revision"))
}

internal fun parseCatalogUnread(result: JSONObject): CatalogUnread {
    val id = result.getString("catalogId")
    require(id.isNotBlank())
    val revision = result.strictCatalogOrder("catalogRevision")
    val rows = result.getJSONArray("sessions")
    val orders = linkedMapOf<CatalogSessionKey, Long>()
    for (index in 0 until rows.length()) {
        val row = rows.getJSONObject(index)
        val key = CatalogSessionKey(row.getString("sessionId"), row.getString("cwd"))
        val order = row.strictCatalogOrder("completionOrder")
        require(order <= revision && key.id.isNotBlank() && key.cwd.isNotBlank())
        require(orders.put(key, order) == null)
    }
    return CatalogUnread(id, revision, orders)
}

private fun JSONObject.strictCatalogOrder(field: String): Long {
    val number = get(field)
    require(number is Int || number is Long)
    return (number as Number).toLong().also { require(it in 0..9_007_199_254_740_991L) }
}

internal fun catalogPinsPath(machineId: String, projectId: String, workspaceId: String): String {
    val machinePrefix = machineApiPath(machineId)
    val workspacePath = machineWorkspacePath(machineId, projectId, workspaceId).removePrefix("$machinePrefix/")
    return "$machinePrefix/navigation/$workspacePath/session-pins"
}

internal suspend fun PiWebClient.sessionCatalog(cwd: String): List<CatalogSession> {
    val path = "${machineApiPath(defaultMachineId)}/sessions?cwd=${URLEncoder.encode(cwd, "UTF-8")}"
    val rows = JSONArray(rawRequest("GET", path))
    return (0 until rows.length()).map { parseCatalogSession(rows.getJSONObject(it)) }
        .distinctBy(CatalogSession::key).sortedByDescending { it.info.modified }
}

internal suspend fun PiWebClient.mutateSessionCatalog(
    action: CatalogBulkAction,
    targets: List<CatalogSessionKey>,
): CatalogBulkResult {
    val path = "${machineApiPath(defaultMachineId)}/sessions/bulk/${action.route}"
    return parseCatalogBulkResult(action, JSONObject(rawRequest("POST", path, catalogBulkPayload(targets))))
}

internal suspend fun PiWebClient.sessionCatalogPins(projectId: String, workspaceId: String): CatalogPins =
    parseCatalogPins(JSONObject(rawRequest("GET", catalogPinsPath(defaultMachineId, projectId, workspaceId))))

internal suspend fun PiWebClient.saveSessionCatalogPins(
    projectId: String, workspaceId: String, value: CatalogPins,
): CatalogPins = parseCatalogPins(JSONObject(rawRequest(
    "PUT", catalogPinsPath(defaultMachineId, projectId, workspaceId), value.toJson(),
)))

internal suspend fun PiWebClient.sessionUnreadCatalog(): CatalogUnread =
    parseCatalogUnread(JSONObject(rawRequest("GET", "${machineApiPath(defaultMachineId)}/sessions/unread")))

internal suspend fun PiWebClient.markCatalogSessionUnread(key: CatalogSessionKey): CatalogUnread =
    parseCatalogUnread(JSONObject(rawRequest("POST", "${machineSessionPath(defaultMachineId, key.id)}/unread",
        JSONObject().put("cwd", key.cwd),
    )))

internal suspend fun PiWebClient.acknowledgeCatalogSession(
    key: CatalogSessionKey,
    observed: CatalogUnread,
): CatalogUnread? {
    val body = observed.acknowledgement(key) ?: return null
    return parseCatalogUnread(JSONObject(rawRequest(
        "POST", "${machineSessionPath(defaultMachineId, key.id)}/unread/acknowledge", body,
    )))
}

internal fun catalogRenameName(input: String, original: String?): String? =
    input.trim().takeIf { it.isNotEmpty() && it != original }

internal suspend fun PiWebClient.renameCatalogSession(key: CatalogSessionKey, name: String) {
    val valid = requireNotNull(catalogRenameName(name, null)) { "会话名称不能为空" }
    val response = JSONObject(rawRequest("POST", "${machineSessionPath(defaultMachineId, key.id)}/name",
        JSONObject().put("cwd", key.cwd).put("name", valid),
    ))
    check(response.opt("accepted") == true) { "服务器未确认会话改名" }
}
