package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

// 管理系 API（マシン・設定・プラグイン・パッケージ・認証・通知）。
// 契約は上流 clients.ts（machinesApi / configApi / pluginsApi / piPackagesApi /
// noticesApi / projectsApi / piWebApi / sessionsApi の auth 系）と
// src/shared/apiTypes.ts に対応する。

private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun machinePrefix(machineId: String): String = machineApiPath(machineId)

// ---- モデル ----

data class MachineInfo(
    val id: String,
    val name: String,
    val kind: String,
    val baseUrl: String?,
    val status: String?,
    val statusMessage: String?,
    val createdAt: String,
    val updatedAt: String,
)

data class MachineHealthInfo(
    val machineId: String,
    val ok: Boolean,
    val checkedAt: String,
    val status: String?,
    val error: String?,
    val raw: JSONObject,
)

enum class ServerInstallKind { PI_PACKAGE, NPM_GLOBAL, LOCAL, DOCKER, DOCKER_DEV }

data class ComponentStatusInfo(
    val component: String,
    val label: String,
    val runtimeVersion: String?,
    val installedVersion: String?,
    val piVersion: String?,
    val available: Boolean,
    val stale: Boolean,
    val error: String?,
    val installation: ServerInstallKind? = null,
)

data class ServerStatusInfo(
    val packageName: String,
    val generatedAt: String,
    val web: ComponentStatusInfo?,
    val sessiond: ComponentStatusInfo?,
    val latestVersion: String?,
    val updateAvailable: Boolean,
    val releaseError: String?,
    val messages: List<Triple<String, String, String>>,
    val releaseCheckedAt: String? = null,
    val releaseSkipped: Boolean = false,
)

data class PluginInfo(
    val id: String,
    val source: String,
    val scope: String,
    val enabled: Boolean,
    val discovered: Boolean,
    val conflict: Boolean,
    val required: Boolean,
    val serverState: String?,
    val serverMessage: String?,
    val restartRequired: Boolean,
)

data class PluginsInfo(
    val plugins: List<PluginInfo>,
    val diagnostics: List<String>,
    val runtimeStatus: String?,
    val runtimeMessage: String?,
    val restartRequired: Boolean,
)

data class PackageInfo(
    val source: String,
    val scope: String,
    val filtered: Boolean,
    val installedPath: String?,
)

data class PackageSuggestion(
    val id: String,
    val label: String,
    val description: String,
    val source: String,
)

data class PackagesInfo(
    val packages: List<PackageInfo>,
    val suggestions: List<PackageSuggestion>,
)

data class ConfigInfo(
    val path: String,
    val exists: Boolean,
    val config: JSONObject,
    val effectiveConfig: JSONObject,
    val envOverrides: JSONObject?,
)

data class AuthProviderInfo(
    val id: String,
    val name: String,
    val authType: String,
    val configured: Boolean,
    val source: String?,
    val label: String?,
    val loginFlow: String?,
)

data class OAuthFlowInfo(
    val flowId: String,
    val providerId: String,
    val providerName: String,
    val status: String,
    val authUrl: String?,
    val authInstructions: String?,
    val deviceUserCode: String?,
    val promptRequestId: String?,
    val promptMessage: String?,
    val promptType: String?,
    val promptPlaceholder: String?,
    val selectRequestId: String?,
    val selectMessage: String?,
    val selectOptions: List<Pair<String, String>>,
    val progress: List<String>,
    val error: String?,
)

data class NoticeInfo(
    val id: String,
    val severity: String,
    val message: String,
    val createdAt: String,
    val source: String?,
)

data class NoticesInfo(
    val daemonInstanceId: String,
    val revision: Long,
    val notices: List<NoticeInfo>,
)

// ---- パース補助 ----

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).ifBlank { null } else null

private fun parseMachine(o: JSONObject): MachineInfo = MachineInfo(
    id = o.optString("id"),
    name = o.optString("name"),
    kind = o.optString("kind"),
    baseUrl = o.optStringOrNull("baseUrl"),
    status = o.optStringOrNull("status"),
    statusMessage = o.optStringOrNull("statusMessage"),
    createdAt = o.optString("createdAt"),
    updatedAt = o.optString("updatedAt"),
)

private fun parseInstallKind(o: JSONObject?): ServerInstallKind? = when (o?.optString("kind")) {
    "pi-package" -> ServerInstallKind.PI_PACKAGE
    "npm-global" -> ServerInstallKind.NPM_GLOBAL
    "local" -> ServerInstallKind.LOCAL
    "docker" -> if (o?.optString("dockerMode") == "dev") ServerInstallKind.DOCKER_DEV else ServerInstallKind.DOCKER
    else -> null
}

private fun parseComponent(o: JSONObject?): ComponentStatusInfo? {
    if (o == null) return null
    return ComponentStatusInfo(
        component = o.optString("component"),
        label = o.optString("label"),
        runtimeVersion = o.optStringOrNull("runtimeVersion"),
        installedVersion = o.optStringOrNull("installedVersion"),
        piVersion = o.optStringOrNull("piVersion"),
        available = o.optBoolean("available"),
        stale = o.optBoolean("stale"),
        error = o.optStringOrNull("error"),
        installation = parseInstallKind(o.optJSONObject("installation")),
    )
}

private fun parsePackages(root: JSONObject): PackagesInfo {
    val packagesArray = root.optJSONArray("packages") ?: JSONArray()
    val packages = List(packagesArray.length()) { i ->
        val o = packagesArray.optJSONObject(i) ?: JSONObject()
        PackageInfo(
            source = o.optString("source"),
            scope = o.optString("scope"),
            filtered = o.optBoolean("filtered"),
            installedPath = o.optStringOrNull("installedPath"),
        )
    }
    val suggestionsArray = root.optJSONArray("installableKnownPackages") ?: JSONArray()
    val suggestions = List(suggestionsArray.length()) { i ->
        val o = suggestionsArray.optJSONObject(i) ?: JSONObject()
        PackageSuggestion(
            id = o.optString("id"),
            label = o.optString("label"),
            description = o.optString("description"),
            source = o.optString("source"),
        )
    }
    return PackagesInfo(packages, suggestions)
}

private fun parseConfig(root: JSONObject): ConfigInfo = ConfigInfo(
    path = root.optString("path"),
    exists = root.optBoolean("exists"),
    config = root.optJSONObject("config") ?: JSONObject(),
    effectiveConfig = root.optJSONObject("effectiveConfig") ?: JSONObject(),
    envOverrides = root.optJSONObject("envOverrides"),
)

private fun parseOAuthFlow(o: JSONObject): OAuthFlowInfo {
    val auth = o.optJSONObject("auth")
    val prompt = o.optJSONObject("prompt")
    val select = o.optJSONObject("select")
    val optionsArray = select?.optJSONArray("options") ?: JSONArray()
    val progressArray = o.optJSONArray("progress") ?: JSONArray()
    return OAuthFlowInfo(
        flowId = o.optString("flowId"),
        providerId = o.optString("providerId"),
        providerName = o.optString("providerName"),
        status = o.optString("status"),
        authUrl = auth?.optStringOrNull("url"),
        authInstructions = auth?.optStringOrNull("instructions"),
        deviceUserCode = auth?.optJSONObject("deviceCode")?.optStringOrNull("userCode"),
        promptRequestId = prompt?.optStringOrNull("requestId"),
        promptMessage = prompt?.optStringOrNull("message"),
        promptType = prompt?.optStringOrNull("promptType"),
        promptPlaceholder = prompt?.optStringOrNull("placeholder"),
        selectRequestId = select?.optStringOrNull("requestId"),
        selectMessage = select?.optStringOrNull("message"),
        selectOptions = List(optionsArray.length()) { i ->
            val option = optionsArray.optJSONObject(i) ?: JSONObject()
            option.optString("value") to option.optString("label")
        },
        progress = List(progressArray.length()) { i -> progressArray.optString(i) },
        error = o.optStringOrNull("error"),
    )
}

private fun parseNotices(root: JSONObject): NoticesInfo {
    val array = root.optJSONArray("notices") ?: JSONArray()
    return NoticesInfo(
        daemonInstanceId = root.optString("daemonInstanceId"),
        revision = root.optLong("revision"),
        notices = List(array.length()) { i ->
            val o = array.optJSONObject(i) ?: JSONObject()
            NoticeInfo(
                id = o.optString("id"),
                severity = o.optString("severity"),
                message = o.optString("message"),
                createdAt = o.optString("createdAt"),
                source = o.optStringOrNull("source"),
            )
        },
    )
}

// ---- サーバー状態 ----

/** pi-web 本体の状態（バージョン・更新有無）。local は api/pi-web/status。 */
suspend fun PiWebClient.serverStatus(
    machineId: String = defaultMachineId,
    refresh: Boolean = false,
): ServerStatusInfo {
    val path = if (machineId == "local") "api/pi-web/status" else "${machinePrefix(machineId)}/pi-web/status"
    val root = JSONObject(rawRequest("GET", if (refresh) "$path?refresh=1" else path))
    val components = root.optJSONObject("components")
    val release = root.optJSONObject("release")
    val messagesArray = root.optJSONArray("messages") ?: JSONArray()
    return ServerStatusInfo(
        packageName = root.optString("packageName"),
        generatedAt = root.optString("generatedAt"),
        web = parseComponent(components?.optJSONObject("web")),
        sessiond = parseComponent(components?.optJSONObject("sessiond")),
        latestVersion = release?.optStringOrNull("latestVersion"),
        updateAvailable = release?.optBoolean("updateAvailable") ?: false,
        releaseError = release?.optStringOrNull("error"),
        releaseCheckedAt = release?.optStringOrNull("checkedAt"),
        releaseSkipped = release?.optBoolean("skipped") == true,
        messages = List(messagesArray.length()) { i ->
            val o = messagesArray.optJSONObject(i) ?: JSONObject()
            Triple(o.optString("severity"), o.optString("title"), o.optString("body"))
        },
    )
}

/** runtime 応答（capabilities 等）を生 JSON で返す。 */
suspend fun PiWebClient.serverRuntimeRaw(): JSONObject =
    JSONObject(rawRequest("GET", "api/pi-web/runtime"))

/** マシン状態スナップショットを生 JSON で返す。 */
suspend fun PiWebClient.machineStatusRaw(machineId: String = defaultMachineId): JSONObject =
    JSONObject(rawRequest("GET", "${machinePrefix(machineId)}/status"))

// ---- リモートマシン ----

suspend fun PiWebClient.machines(): List<MachineInfo> {
    val root = JSONObject(rawRequest("GET", "api/machines"))
    val array = root.optJSONArray("machines") ?: JSONArray()
    return List(array.length()) { i -> parseMachine(array.optJSONObject(i) ?: JSONObject()) }
}

suspend fun PiWebClient.addMachine(name: String, baseUrl: String, token: String?): MachineInfo {
    val body = JSONObject().put("name", name).put("baseUrl", baseUrl)
    if (!token.isNullOrBlank()) body.put("token", token)
    return parseMachine(JSONObject(rawRequest("POST", "api/machines", body)))
}

suspend fun PiWebClient.renameMachine(machineId: String, name: String): MachineInfo =
    parseMachine(
        JSONObject(
            rawRequest("PATCH", "api/machines/${enc(machineId)}", JSONObject().put("name", name)),
        ),
    )

suspend fun PiWebClient.deleteMachine(machineId: String) {
    rawRequest("DELETE", "api/machines/${enc(machineId)}")
}

suspend fun PiWebClient.machineHealth(machineId: String): MachineHealthInfo {
    val root = JSONObject(rawRequest("GET", "api/machines/${enc(machineId)}/health"))
    return MachineHealthInfo(
        machineId = root.optString("machineId", machineId),
        ok = root.optBoolean("ok"),
        checkedAt = root.optString("checkedAt"),
        status = root.optStringOrNull("status"),
        error = root.optStringOrNull("error"),
        raw = root,
    )
}

suspend fun PiWebClient.machineRuntimeRaw(machineId: String, refresh: Boolean = false): JSONObject {
    val path = "api/machines/${enc(machineId)}/runtime" + if (refresh) "?refresh=1" else ""
    return JSONObject(rawRequest("GET", path))
}

// ---- プロジェクト管理 ----

suspend fun PiWebClient.addProject(
    path: String,
    name: String?,
    create: Boolean,
    machineId: String = defaultMachineId,
): Project {
    val body = JSONObject().put("path", path).put("create", create)
    if (!name.isNullOrBlank()) body.put("name", name)
    val o = JSONObject(rawRequest("POST", "${machinePrefix(machineId)}/projects", body))
    return Project(o.optString("id"), o.optString("name"), o.optString("path"))
}

suspend fun PiWebClient.closeProject(projectId: String, machineId: String = defaultMachineId) {
    rawRequest("DELETE", machineProjectPath(machineId, projectId))
}

/** 追加ダイアログ用のディレクトリ候補。 */
suspend fun PiWebClient.projectDirectories(
    query: String,
    machineId: String = defaultMachineId,
): List<String> {
    val array = JSONArray(
        rawRequest("GET", "${machineApiPath(machineId)}/project-directories?q=${enc(query)}"),
    )
    return List(array.length()) { i ->
        (array.optJSONObject(i)?.opt("path") as? String).orEmpty()
    }.filter { it.isNotBlank() }
}

// ---- プラグイン ----

suspend fun PiWebClient.plugins(machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): PluginsInfo {
    val path = if (machineId == null) "api/plugins" else "${machinePrefix(machineId)}/plugins"
    val root = JSONObject(rawRequest("GET", path))
    val array = root.optJSONArray("plugins") ?: JSONArray()
    val diagnosticsArray = root.optJSONArray("diagnostics") ?: JSONArray()
    val runtime = root.optJSONObject("serverRuntime")
    return PluginsInfo(
        plugins = List(array.length()) { i ->
            val o = array.optJSONObject(i) ?: JSONObject()
            val server = o.optJSONObject("server")
            PluginInfo(
                id = o.optString("id"),
                source = o.optString("source"),
                scope = o.optString("scope"),
                enabled = o.optBoolean("enabled"),
                discovered = o.optBoolean("discovered"),
                conflict = o.optBoolean("conflict"),
                required = o.optBoolean("required"),
                serverState = server?.optStringOrNull("state"),
                serverMessage = server?.optStringOrNull("message"),
                restartRequired = server?.optBoolean("restartRequired") ?: false,
            )
        },
        diagnostics = List(diagnosticsArray.length()) { i ->
            val o = diagnosticsArray.optJSONObject(i) ?: JSONObject()
            listOf(o.optString("kind"), o.optString("source"), o.optString("message"))
                .filter { it.isNotBlank() }
                .joinToString(": ")
        },
        runtimeStatus = runtime?.optStringOrNull("status"),
        runtimeMessage = runtime?.optStringOrNull("message"),
        restartRequired = runtime?.optBoolean("restartRequired") ?: false,
    )
}

// ---- Pi パッケージ ----

private fun packagePath(endpoint: String, machineId: String?): String {
    val basePath = if (machineId == null) "api/pi-packages" else "${machinePrefix(machineId)}/pi-packages"
    return if (endpoint.isEmpty()) basePath else "$basePath/$endpoint"
}

suspend fun PiWebClient.packages(machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): PackagesInfo =
    parsePackages(JSONObject(rawRequest("GET", packagePath("", machineId))))

suspend fun PiWebClient.installPackage(source: String, machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): PackagesInfo =
    parsePackages(
        JSONObject(
            rawRequest("POST", packagePath("install", machineId), JSONObject().put("source", source)),
        ),
    )

suspend fun PiWebClient.removePackage(
    source: String,
    scope: String?,
    machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID },
): PackagesInfo {
    val body = JSONObject().put("source", source)
    if (!scope.isNullOrBlank()) body.put("scope", scope)
    return parsePackages(JSONObject(rawRequest("POST", packagePath("remove", machineId), body)))
}

/** source 省略時は全パッケージ更新。 */
suspend fun PiWebClient.updatePackage(source: String?, machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): PackagesInfo {
    val body = JSONObject()
    if (!source.isNullOrBlank()) body.put("source", source)
    return parsePackages(JSONObject(rawRequest("POST", packagePath("update", machineId), body)))
}

// ---- 設定 ----

private fun configPath(machineId: String?): String =
    if (machineId == null) "api/config" else "${machinePrefix(machineId)}/config"

suspend fun PiWebClient.config(machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): ConfigInfo =
    parseConfig(JSONObject(rawRequest("GET", configPath(machineId))))

/** 部分更新。set はキー→値、unset は削除するキー一覧。 */
suspend fun PiWebClient.updateConfig(
    set: JSONObject?,
    unset: List<String>,
    machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID },
): ConfigInfo {
    val body = JSONObject()
    if (set != null) body.put("set", set)
    if (unset.isNotEmpty()) body.put("unset", JSONArray(unset))
    return parseConfig(JSONObject(rawRequest("PATCH", configPath(machineId), body)))
}

/** 設定全体の置き換え。 */
suspend fun PiWebClient.saveConfig(config: JSONObject, machineId: String? = defaultMachineId.takeUnless { it == LOCAL_MACHINE_ID }): ConfigInfo =
    parseConfig(
        JSONObject(
            rawRequest("PUT", configPath(machineId), JSONObject().put("config", config)),
        ),
    )

// ---- モデルプロバイダ認証 ----

suspend fun PiWebClient.authProviders(
    mode: String? = null,
    authType: String? = null,
    machineId: String = defaultMachineId,
): List<AuthProviderInfo> {
    val params = mutableListOf<String>()
    if (mode != null) params += "mode=${enc(mode)}"
    if (authType != null) params += "authType=${enc(authType)}"
    val query = if (params.isEmpty()) "" else "?" + params.joinToString("&")
    val root = JSONObject(rawRequest("GET", "${machinePrefix(machineId)}/auth/providers$query"))
    val array = root.optJSONArray("providers") ?: JSONArray()
    return List(array.length()) { i ->
        val o = array.optJSONObject(i) ?: JSONObject()
        val status = o.optJSONObject("status")
        AuthProviderInfo(
            id = o.optString("id"),
            name = o.optString("name"),
            authType = o.optString("authType"),
            configured = status?.optBoolean("configured") ?: false,
            source = status?.optStringOrNull("source"),
            label = status?.optStringOrNull("label"),
            loginFlow = o.optStringOrNull("loginFlow"),
        )
    }
}

suspend fun PiWebClient.startOAuthLogin(
    providerId: String,
    machineId: String = defaultMachineId,
): OAuthFlowInfo = parseOAuthFlow(
    JSONObject(
        rawRequest(
            "POST",
            "${machinePrefix(machineId)}/auth/oauth",
            JSONObject().put("providerId", providerId),
        ),
    ),
)

suspend fun PiWebClient.startApiKeyLogin(
    providerId: String,
    machineId: String = defaultMachineId,
): OAuthFlowInfo = parseOAuthFlow(
    JSONObject(
        rawRequest(
            "POST",
            "${machinePrefix(machineId)}/auth/api-key/interactive",
            JSONObject().put("providerId", providerId),
        ),
    ),
)

suspend fun PiWebClient.oauthFlow(flowId: String, machineId: String = defaultMachineId): OAuthFlowInfo =
    parseOAuthFlow(
        JSONObject(rawRequest("GET", "${machinePrefix(machineId)}/auth/oauth/${enc(flowId)}")),
    )

suspend fun PiWebClient.respondOAuthFlow(
    flowId: String,
    requestId: String,
    value: String,
    machineId: String = defaultMachineId,
): OAuthFlowInfo = parseOAuthFlow(
    JSONObject(
        rawRequest(
            "POST",
            "${machinePrefix(machineId)}/auth/oauth/${enc(flowId)}/respond",
            JSONObject().put("requestId", requestId).put("value", value),
        ),
    ),
)

suspend fun PiWebClient.cancelOAuthFlow(
    flowId: String,
    machineId: String = defaultMachineId,
): OAuthFlowInfo = parseOAuthFlow(
    JSONObject(
        rawRequest("POST", "${machinePrefix(machineId)}/auth/oauth/${enc(flowId)}/cancel", JSONObject()),
    ),
)

suspend fun PiWebClient.logoutProvider(providerId: String, machineId: String = defaultMachineId) {
    rawRequest(
        "POST",
        "${machinePrefix(machineId)}/auth/logout",
        JSONObject().put("providerId", providerId),
    )
}

// ---- サーバー通知 ----

suspend fun PiWebClient.notices(machineId: String = defaultMachineId): NoticesInfo =
    parseNotices(JSONObject(rawRequest("GET", "${machinePrefix(machineId)}/notices")))

suspend fun PiWebClient.dismissNotice(
    daemonInstanceId: String,
    noticeId: String,
    machineId: String = defaultMachineId,
): NoticesInfo = parseNotices(
    JSONObject(
        rawRequest(
            "POST",
            "${machinePrefix(machineId)}/notices/dismiss",
            JSONObject().put("daemonInstanceId", daemonInstanceId).put("noticeId", noticeId),
        ),
    ),
)
