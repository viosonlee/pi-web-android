package org.viosonlee.piweb

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import okhttp3.WebSocket
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.viosonlee.piweb.api.ChatMessage
import org.viosonlee.piweb.api.ChatPart
import org.viosonlee.piweb.api.PartKind
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.api.SessionStatus
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.AskRequestInfo
import org.viosonlee.piweb.api.ModelInfo
import org.viosonlee.piweb.api.PendingDialogInfo
import org.viosonlee.piweb.api.SlashCommandInfo
import org.viosonlee.piweb.api.chatAnswerDialog
import org.viosonlee.piweb.api.chatCancelAsk
import org.viosonlee.piweb.api.chatCancelDialog
import org.viosonlee.piweb.api.chatCommands
import org.viosonlee.piweb.api.chatModels
import org.viosonlee.piweb.api.chatRespondToCommand
import org.viosonlee.piweb.api.chatRunCommand
import org.viosonlee.piweb.api.chatSetModel
import org.viosonlee.piweb.api.chatSetThinkingLevel
import org.viosonlee.piweb.api.chatStatus
import org.viosonlee.piweb.api.chatSubmitAsk
import org.viosonlee.piweb.api.chatThinkingLevels
import org.viosonlee.piweb.api.parseAskRequest
import org.viosonlee.piweb.ui.AskCard
import org.viosonlee.piweb.ui.DialogCard
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.ManageScreen
import org.viosonlee.piweb.ui.MarkdownText
import org.viosonlee.piweb.ui.ModelPickerDialog
import org.viosonlee.piweb.ui.SlashCommandHints
import org.viosonlee.piweb.ui.AutoUpdateCheck
import org.viosonlee.piweb.ui.TerminalScreen
import org.viosonlee.piweb.ui.ThinkingLevelPickerDialog

/** Accepts an entry link, a bare token, or a full pi_auth cookie; returns the Cookie header value. */
private fun normalizeCookie(input: String): String {
    // 貼り付け時の改行・空白混入に耐えるよう、空白を除去してから令牌を探す
    val compact = input.replace(Regex("\\s+"), "")
    val named = Regex("(?<![A-Za-z0-9_])pi_auth=([0-9a-fA-F]{64})(?![0-9a-fA-F])").find(compact)?.groupValues?.get(1)
    val token = named ?: Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{64}(?![0-9a-fA-F])").findAll(compact).lastOrNull()?.value
    return if (token != null) "pi_auth=$token" else ""
}

/** If the auth field holds an entry link and the URL field is empty, derive the base URL from it. */
private fun normalizeBaseUrl(baseUrl: String, authInput: String): String {
    val compact = baseUrl.replace(Regex("\\s+"), "")
    val authCompact = authInput.replace(Regex("\\s+"), "")
    val authOrigin = Regex("https?://[^/?#]+").find(authCompact)?.value
    // 認証欄に完全な入口リンク（origin+令牌）がある場合、令牌を旧サーバーへ送らないよう
    // その origin を優先する。
    if (authOrigin != null && normalizeCookie(authCompact).isNotBlank()) return authOrigin
    val origin = Regex("https?://[^/?#]+").find(compact)?.value
    if (origin != null) return origin
    return authOrigin ?: compact.trimEnd('/')
}

private fun isValidBaseUrl(url: String): Boolean {
    val parsed = okhttp3.HttpUrl.Companion.run { url.toHttpUrlOrNull() } ?: return false
    return (parsed.scheme == "http" || parsed.scheme == "https") && parsed.host.isNotBlank()
}

private sealed interface Screen {
    data object Settings : Screen
    data object Projects : Screen
    data class Sessions(val project: Project, val workspace: Workspace) : Screen
    data class Chat(val session: SessionInfo, val project: Project, val workspace: Workspace, val initialDraft: String = "") : Screen
    data class Files(val project: Project, val workspace: Workspace) : Screen
    data class Terminal(val project: Project, val workspace: Workspace) : Screen
    data object Manage : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            org.viosonlee.piweb.ui.PiWebTheme {
                Surface(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                    PiWebApp(this)
                }
            }
        }
    }
}

@Composable
private fun PiWebApp(context: Context) {
    val prefs = remember { context.getSharedPreferences("servers", Context.MODE_PRIVATE) }
    // 起動時に現在分と保存済み全サーバーの Cookie を読み、旧平文は暗号化して回書きする。
    val loaded = remember { loadAndMigrateProfiles(prefs) }
    var profile by remember { mutableStateOf(loaded.profile) }
    var savedProfiles by remember { mutableStateOf(loaded.savedProfiles) }
    var authError by remember { mutableStateOf(loaded.authError) }
    var screen by remember {
        mutableStateOf<Screen>(
            if (profile.baseUrl.isBlank() || authError != null) Screen.Settings else Screen.Projects,
        )
    }
    val client = remember(profile) { PiWebClient(profile) }
    AutoUpdateCheck()
    androidx.activity.compose.BackHandler(enabled = screen !is Screen.Projects) {
        screen = when (val current = screen) {
            is Screen.Chat -> Screen.Sessions(current.project, current.workspace)
            is Screen.Files -> Screen.Sessions(current.project, current.workspace)
            is Screen.Terminal -> Screen.Sessions(current.project, current.workspace)
            else -> Screen.Projects
        }
    }

    when (val current = screen) {
        Screen.Settings -> SettingsScreen(
            initial = profile,
            savedProfiles = savedProfiles,
            authError = authError,
            onSwitch = { chosen ->
                if (chosen.cookie.isNotBlank()) authError = null
                profile = chosen
                persistProfile(prefs, chosen)
                screen = Screen.Projects
            },
            onDelete = { target ->
                savedProfiles = savedProfiles.filter { it.baseUrl != target.baseUrl }
                persistProfiles(prefs, savedProfiles)
                if (target.baseUrl == profile.baseUrl) {
                    profile = ServerProfile("", "", "")
                    prefs.edit().remove("name").remove("baseUrl").remove("cookie").apply()
                }
            },
            onSave = { saved ->
                authError = null
                savedProfiles = (savedProfiles.filter { it.baseUrl != saved.baseUrl } + saved)
                persistProfiles(prefs, savedProfiles)
                persistProfile(prefs, saved)
                profile = saved
                screen = Screen.Projects
            },
        )
        Screen.Projects -> ProjectsScreen(
            client = client,
            serverName = profile.name.ifBlank { profile.baseUrl },
            onOpenSettings = { screen = Screen.Settings },
            onOpenWorkspace = { project, workspace -> screen = Screen.Sessions(project, workspace) },
            onOpenManage = { screen = Screen.Manage },
        )
        Screen.Manage -> ManageScreen(client = client, onBack = { screen = Screen.Projects })
        is Screen.Files -> FilesScreen(
            client = client, project = current.project, workspace = current.workspace,
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
        )
        is Screen.Terminal -> TerminalScreen(
            client = client, projectId = current.project.id,
            workspaceId = current.workspace.id, workspacePath = current.workspace.path,
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
        )
        is Screen.Sessions -> SessionsScreen(
            client = client,
            project = current.project,
            workspace = current.workspace,
            onBack = { screen = Screen.Projects },
            onOpenSession = { screen = Screen.Chat(it, current.project, current.workspace) },
            onOpenFiles = { screen = Screen.Files(current.project, current.workspace) },
            onOpenTerminal = { screen = Screen.Terminal(current.project, current.workspace) },
        )
        is Screen.Chat -> androidx.compose.runtime.key(current.session.id) {
            ChatScreen(
            client = client,
            session = current.session,
            initialDraft = current.initialDraft,
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
            onSwitchSession = { s2, d -> screen = Screen.Chat(s2, current.project, current.workspace, d ?: "") },
            )
        }
    }
}

private data class LoadedProfiles(
    val profile: ServerProfile,
    val savedProfiles: List<ServerProfile>,
    val authError: String?,
)

/**
 * 保存済みプロファイルの読み込みと旧平文 Cookie の移行。
 * 現在分・保存済み全件を復号し、成功したものは暗号化して回書きする
 * （旧平文が端末に残らないようにする）。復号に失敗した分は元の暗号文を
 * 消さずに残し、authError で再認証を明示する（空 Cookie で黙って進まない）。
 */
private fun loadAndMigrateProfiles(
    prefs: android.content.SharedPreferences,
): LoadedProfiles {
    val secure = org.viosonlee.piweb.api.SecureStore
    var authError: String? = null

    val currentRawCookie = prefs.getString("cookie", "") ?: ""
    var currentCookie = ""
    var currentOk = true
    try {
        currentCookie = secure.decrypt(currentRawCookie)
    } catch (e: Exception) {
        currentOk = false
        authError = e.message
    }
    val profile = ServerProfile(
        name = prefs.getString("name", "") ?: "",
        baseUrl = normalizeBaseUrl(prefs.getString("baseUrl", "") ?: "", ""),
        cookie = currentCookie,
    )

    // (プロファイル, 保存されていた生の Cookie 文字列, 復号成功か)
    val entries = mutableListOf<Triple<ServerProfile, String, Boolean>>()
    val raw = prefs.getString("profiles", null)
    if (raw != null) {
        runCatching {
            val array = org.json.JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val rawCookie = o.optString("cookie")
                var cookie = ""
                var ok = true
                try {
                    cookie = secure.decrypt(rawCookie)
                } catch (e: Exception) {
                    ok = false
                    if (authError == null) authError = e.message
                }
                entries += Triple(
                    ServerProfile(o.optString("name"), normalizeBaseUrl(o.optString("baseUrl"), ""), cookie),
                    rawCookie,
                    ok,
                )
            }
        }
    }

    // 移行回書き: 復号できた分は暗号化し直し、失敗分は元の値を保持する。
    val editor = prefs.edit()
    editor.putString("baseUrl", profile.baseUrl)
    if (currentOk) editor.putString("cookie", secure.encrypt(currentCookie))
    if (raw != null) {
        val array = org.json.JSONArray()
        for ((saved, rawCookie, ok) in entries) {
            array.put(
                org.json.JSONObject()
                    .put("name", saved.name)
                    .put("baseUrl", saved.baseUrl)
                    .put("cookie", if (ok) secure.encrypt(saved.cookie) else rawCookie),
            )
        }
        editor.putString("profiles", array.toString())
    }
    editor.apply()

    val list = entries.map { it.first }.toMutableList()
    if (profile.baseUrl.isNotBlank() && list.none { it.baseUrl == profile.baseUrl }) {
        list += profile
    }
    return LoadedProfiles(profile, list, authError)
}

private fun persistProfiles(prefs: android.content.SharedPreferences, profiles: List<ServerProfile>) {
    // 解密失敗分（空 Cookie）で既存の保存値を上書きしない。
    val existing = runCatching {
        val arr = org.json.JSONArray(prefs.getString("profiles", "[]"))
        (0 until arr.length()).associate {
            val o = arr.getJSONObject(it)
            o.optString("baseUrl") to o.optString("cookie")
        }
    }.getOrDefault(emptyMap())
    val array = org.json.JSONArray()
    for (profile in profiles) {
        if (profile.cookie.isBlank() && !existing[profile.baseUrl].isNullOrBlank()) {
            array.put(
                org.json.JSONObject()
                    .put("name", profile.name)
                    .put("baseUrl", profile.baseUrl)
                    .put("cookie", existing[profile.baseUrl]),
            )
            continue
        }
        array.put(
            org.json.JSONObject()
                .put("name", profile.name)
                .put("baseUrl", profile.baseUrl)
                .put("cookie", org.viosonlee.piweb.api.SecureStore.encrypt(profile.cookie)),
        )
    }
    prefs.edit().putString("profiles", array.toString()).apply()
}

private fun persistProfile(prefs: android.content.SharedPreferences, profile: ServerProfile) {
    if (profile.cookie.isBlank() && !prefs.getString("cookie", "").isNullOrBlank()) return
    prefs.edit()
        .putString("name", profile.name)
        .putString("baseUrl", profile.baseUrl)
        .putString("cookie", org.viosonlee.piweb.api.SecureStore.encrypt(profile.cookie))
        .apply()
}

@Composable
private fun SettingsScreen(
    initial: ServerProfile,
    savedProfiles: List<ServerProfile>,
    authError: String?,
    onSwitch: (ServerProfile) -> Unit,
    onDelete: (ServerProfile) -> Unit,
    onSave: (ServerProfile) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var cookie by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp)
            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("PI WEB 服务器设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        authError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        }
        if (savedProfiles.isNotEmpty()) {
            Text("已保存的服务器", fontWeight = FontWeight.Bold)
            for (saved in savedProfiles) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(saved.name.ifBlank { saved.baseUrl }, fontWeight = FontWeight.Bold)
                        Text(saved.baseUrl, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onSwitch(saved) }) { Text("连接") }
                    TextButton(onClick = { onDelete(saved) }) { Text("删除") }
                }
            }
            HorizontalDivider()
        }
        Text(
            "填写 pi-web 的 HTTPS 入口。认证栏粘贴入口链接整条、" +
                "只粘令牌或 pi_auth=令牌，都会自动整理。",
            fontSize = 13.sp,
        )
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("显示名（例：平板 / arm-main）") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("基础 URL（例：https://pi.example.org）") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = cookie, onValueChange = { cookie = it },
            label = { Text("在此粘贴入口链接（必填）") },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSave(
                    ServerProfile(
                        name.trim(),
                        normalizeBaseUrl(baseUrl, cookie),
                        normalizeCookie(cookie).ifBlank { normalizeCookie(baseUrl) },
                    ),
                )
            },
            enabled = isValidBaseUrl(normalizeBaseUrl(baseUrl, cookie)) && (normalizeCookie(cookie).isNotBlank() || normalizeCookie(baseUrl).isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存并连接") }
    }
}

@Composable
private fun ProjectsScreen(
    client: PiWebClient,
    serverName: String,
    onOpenSettings: () -> Unit,
    onOpenWorkspace: (Project, Workspace) -> Unit,
    onOpenManage: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val rows = remember { mutableStateListOf<Pair<Project, Workspace>>() }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(client, reloadKey) {
        loading = true
        error = null
        try {
            rows.clear()
            for (project in client.projects()) {
                val workspaces = runCatching { client.workspaces(project.id) }.getOrDefault(emptyList())
                if (workspaces.isEmpty()) {
                    rows += project to Workspace(project.id, project.id, project.path, project.name, true)
                } else {
                    workspaces.forEach { rows += project to it }
                }
            }
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("项目", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(serverName, fontSize = 12.sp)
            }
            TextButton(onClick = { reloadKey++ }) { Text("刷新") }
            TextButton(onClick = onOpenManage) { Text("管理") }
            TextButton(onClick = onOpenSettings) { Text("设置") }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text("连接错误：$error", color = MaterialTheme.colorScheme.error)
            rows.isEmpty() -> Text("没有项目，请在 Web 版添加。")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows) { (project, workspace) ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onOpenWorkspace(project, workspace) },
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                if (workspace.isMain) project.name else "${project.name} / ${workspace.label}",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(workspace.path, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionsScreen(
    client: PiWebClient,
    project: Project,
    workspace: Workspace,
    onBack: () -> Unit,
    onOpenSession: (SessionInfo) -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val sessions = remember { mutableStateListOf<SessionInfo>() }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(client, workspace.path, reloadKey) {
        loading = true
        error = null
        try {
            sessions.clear()
            sessions += client.sessions(workspace.path).filter { !it.archived }
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text(project.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(workspace.path, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            TextButton(onClick = onOpenFiles) { Text("文件") }
            TextButton(onClick = onOpenTerminal) { Text("终端") }
            Button(onClick = {
                scope.launch {
                    runCatching { client.startSession(workspace.path) }
                        .onSuccess(onOpenSession)
                        .onFailure { error = it.message }
                }
            }) { Text("新建") }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text("错误：$error", color = MaterialTheme.colorScheme.error)
            sessions.isEmpty() -> Text("没有会话，点「新建」开始。")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sessions) { session ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenSession(session) },
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(session.title, fontWeight = FontWeight.Bold, maxLines = 2)
                            Text(
                                "${session.messageCount} 条 · ${session.modified.take(16).replace('T', ' ')}",
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(client: PiWebClient, session: SessionInfo, onBack: () -> Unit, initialDraft: String = "", onSwitchSession: (SessionInfo, String?) -> Unit = { _, _ -> }) {
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var status by remember { mutableStateOf(SessionStatus(false, false, null, null)) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf(initialDraft) }
    var sending by remember { mutableStateOf(false) }
    var watermark by remember { mutableStateOf(0L) }
    val listState = rememberLazyListState()
    var models by remember { mutableStateOf<List<ModelInfo>>(emptyList()) }
    var showModels by remember { mutableStateOf(false) }
    var thinkingLevels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showThinking by remember { mutableStateOf(false) }
    var commands by remember { mutableStateOf<List<SlashCommandInfo>>(emptyList()) }
    var pendingDialogs by remember { mutableStateOf<List<PendingDialogInfo>>(emptyList()) }
    var askRequest by remember { mutableStateOf<AskRequestInfo?>(null) }
    var commandSelect by remember { mutableStateOf<org.viosonlee.piweb.api.CommandResultInfo?>(null) }
    var attachment by remember { mutableStateOf<PendingAttachment?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickAttachment = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                // 読み取りは IO スレッドで上限付きに行い、超過したら即座に打ち切る。
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val mime = resolver.getType(uri) ?: "application/octet-stream"
                        val name = queryDisplayName(resolver, uri)
                            ?: uri.lastPathSegment?.substringAfterLast('/')
                            ?: "attachment"
                        val input = resolver.openInputStream(uri)
                            ?: throw IllegalStateException("无法读取文件")
                        val bytes = input.use { stream ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                total += read
                                require(total <= MAX_ATTACHMENT_BYTES) { "附件超过 10MB" }
                                out.write(buffer, 0, read)
                            }
                            out.toByteArray()
                        }
                        PendingAttachment(
                            name = name,
                            mimeType = mime,
                            base64 = android.util.Base64.encodeToString(
                                bytes,
                                android.util.Base64.NO_WRAP,
                            ),
                        )
                    }
                }.onSuccess { attachment = it }
                    .onFailure { error = it.message }
            }
        }
    }

    LaunchedEffect(client, session.id) {
        runCatching { models = client.chatModels(session) }
        runCatching { thinkingLevels = client.chatThinkingLevels(session) }
        runCatching { commands = client.chatCommands(session) }
    }
    LaunchedEffect(client, session.id, status.isStreaming) {
        runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
    }

    fun applyEvent(event: JSONObject) {
        val seq = event.optLong("seq", 0)
        if (seq in 1..watermark) return
        if (seq > watermark) watermark = seq
        when (event.optString("type")) {
            "message.append", "assistant.start" -> {
                event.optJSONObject("message")?.let { raw ->
                    val streamId = raw.optString("streamId").ifBlank { null }
                        ?: event.optString("streamId").ifBlank { null }
                    val parsed = PiWebClient.parseMessage(raw)
                    messages += parsed.copy(streamId = streamId)
                    val ask = raw.optJSONObject("details")?.optJSONObject("ask")
                        ?.let { parseAskRequest(it) }
                    if (ask != null) askRequest = ask
                    else if (parsed.role in setOf("user", "assistant", "toolResult") || raw.optString("customType") == "pi-web.ask.answers") askRequest = null
                }
            }
            // 最終メッセージでストリーミング途中の行を校正する（上流 applyFinalMessage 相当）。
            "message.end" -> event.optJSONObject("message")?.let { raw ->
                applyFinalMessage(messages, raw)
                val ask = raw.optJSONObject("details")?.optJSONObject("ask")
                    ?.let { parseAskRequest(it) }
                if (ask != null) askRequest = ask
                else if (raw.optString("customType") == "pi-web.ask.answers" ||
                    raw.optString("role") in setOf("user", "assistant", "toolResult")
                ) askRequest = null
            }
            "dialog.opened", "dialog.closed" -> scope.launch {
                runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
            }
            "assistant.delta" -> appendDelta(
                messages, PartKind.TEXT, event.optString("text"),
                event.optString("streamId").ifBlank { null },
            )
            "assistant.thinking.delta" -> appendDelta(
                messages, PartKind.THINKING, event.optString("text"),
                event.optString("streamId").ifBlank { null },
            )
            "tool.start" -> messages += ChatMessage(
                "tool",
                listOf(ChatPart(PartKind.TOOL_CALL, event.optString("summary"), event.optString("toolName"))),
                streamId = event.optString("toolCallId").ifBlank { null },
            )
            "tool.update" -> {
                val toolCallId = event.optString("toolCallId").ifBlank { null }
                val index = if (toolCallId == null) -1 else
                    messages.indexOfLast { it.streamId == toolCallId }
                if (index >= 0) {
                    messages[index] = messages[index].copy(
                        parts = listOf(
                            ChatPart(
                                PartKind.TOOL_RESULT,
                                event.optString("text"),
                                event.optString("toolName"),
                            ),
                        ),
                    )
                }
            }
            "tool.end" -> {
                val toolCallId = event.optString("toolCallId").ifBlank { null }
                val finished = ChatMessage(
                    "tool",
                    listOf(ChatPart(PartKind.TOOL_RESULT, event.optString("text"), event.optString("toolName"))),
                    streamId = toolCallId,
                )
                val index = if (toolCallId == null) -1 else
                    messages.indexOfLast { it.streamId == toolCallId }
                if (index >= 0) messages[index] = finished else messages += finished
                event.optJSONObject("details")?.let { details ->
                    details.optJSONObject("ask")?.let { parseAskRequest(it) }?.let { askRequest = it }
                }
            }
            "status.update" -> status = PiWebClient.parseStatus(event.optJSONObject("status"))
            "agent.start" -> status = status.copy(isStreaming = true)
            "agent.end" -> status = status.copy(isStreaming = false)
            "session.error" -> error = event.optString("message")
            else -> Unit
        }
    }

    DisposableEffect(client, session.id) {
        var socket: WebSocket? = null
        var disposed = false
        var generation = 0
        var attempt = 0
        // 状態機械: 接続確立 (onOpen) → スナップショット → バッファ対帳 → live。
        // ハンドシェイク完了前にスナップショットを取ると購読窓が開くため、順序を守る。
        // 世代番号で旧接続のコールバック・遅いスナップショットを無効化する。
        fun connect() {
            val gen = ++generation
            val buffered = mutableListOf<JSONObject>()
            var live = false
            var reconnectScheduled = false

            fun scheduleReconnect() {
                if (disposed || reconnectScheduled || gen != generation) return
                reconnectScheduled = true
                scope.launch {
                    if (disposed || gen != generation) return@launch
                    error = "连接断开，正在自动重连…"
                    val backoff = minOf(1000L * (1L shl minOf(attempt, 4)), 15000L)
                    attempt++
                    kotlinx.coroutines.delay(backoff)
                    if (!disposed && gen == generation) connect()
                }
            }

            socket = client.sessionEvents(
                session,
                onEvent = { event ->
                    scope.launch {
                        if (disposed || gen != generation) return@launch
                        if (live) {
                            applyEvent(event)
                        } else if (buffered.size >= MAX_BUFFERED_EVENTS) {
                            // バッファ上限超過: 取りこぼしを黙認せず再同期する。
                            socket?.close(1011, "buffer overflow")
                            scheduleReconnect()
                        } else {
                            buffered += event
                        }
                    }
                },
                onClosed = { scheduleReconnect() },
                onOpen = {
                    scope.launch {
                        if (disposed || gen != generation) return@launch
                        var synced = false
                        var tries = 0
                        while (!synced && !disposed && gen == generation) {
                            try {
                                val snapshot = client.transcriptSnapshot(session)
                                if (disposed || gen != generation) return@launch
                                messages.clear()
                                messages += snapshot.messages
                                snapshot.partial?.let { messages += it }
                                askRequest = snapshot.ask
                                status = snapshot.status
                                watermark = snapshot.seq
                                error = null
                                live = true
                                buffered.filter { it.optLong("seq", 0) > snapshot.seq }
                                    .sortedBy { it.optLong("seq", 0) }
                                    .forEach { applyEvent(it) }
                                buffered.clear()
                                attempt = 0
                                synced = true
                                runCatching {
                                    pendingDialogs = client.chatStatus(session).pendingDialogs
                                }
                            } catch (e: Exception) {
                                tries++
                                if (tries >= 3) {
                                    error = "同步失败：${e.message}，正在重连…"
                                    socket?.close(1011, "snapshot failed")
                                    scheduleReconnect()
                                    return@launch
                                } else {
                                    kotlinx.coroutines.delay(1000L * tries)
                                }
                            }
                        }
                    }
                },
            )
        }
        connect()
        onDispose {
            disposed = true
            generation++
            socket?.close(1000, "leave")
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text(session.title, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    listOfNotNull(
                        status.modelLabel,
                        status.thinkingLevel?.let { "思考：$it" },
                        if (status.isStreaming) "运行中" else null,
                    ).joinToString(" · "),
                    fontSize = 11.sp,
                )
            }
            TextButton(onClick = { showModels = true }) { Text("模型") }
            TextButton(onClick = { showThinking = true }) { Text("思考") }
            if (status.isStreaming) {
                OutlinedButton(onClick = {
                    scope.launch { runCatching { client.abort(session) } }
                }) { Text("停止") }
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages) { message -> MessageBubble(message) }
        }
        for (dialog in pendingDialogs) {
            DialogCard(
                dialog = dialog,
                onAnswer = { value ->
                    scope.launch {
                        runCatching { client.chatAnswerDialog(session, dialog.dialogId, value) }.onFailure { error = it.message }
                        runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
                    }
                },
                onCancel = {
                    scope.launch {
                        runCatching { client.chatCancelDialog(session, dialog.dialogId) }.onFailure { error = it.message }
                        runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
                    }
                },
            )
        }
        askRequest?.let { ask ->
            AskCard(
                request = ask,
                onSubmit = { answers ->
                    scope.launch {
                        runCatching { client.chatSubmitAsk(session, ask.askId, answers) }
                            .onSuccess { if (askRequest?.askId == ask.askId) askRequest = null }
                            .onFailure { error = it.message }
                    }
                },
                onCancel = {
                    scope.launch {
                        runCatching { client.chatCancelAsk(session, ask.askId) }
                            .onSuccess { if (askRequest?.askId == ask.askId) askRequest = null }
                            .onFailure { error = "取消失败：${it.message}" }
                    }
                },
            )
        }
        commandSelect?.let { select ->
            AlertDialog(
                onDismissRequest = { commandSelect = null },
                title = { Text(select.title ?: "请选择") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(
                            androidx.compose.foundation.rememberScrollState(),
                        ),
                    ) {
                        select.options.forEach { option ->
                            TextButton(onClick = {
                                commandSelect = null
                                scope.launch {
                                    runCatching {
                                        client.chatRespondToCommand(
                                            session, select.requestId!!, option.value,
                                        )
                                    }.onSuccess { result ->
                                        result.message?.takeIf { it.isNotBlank() }
                                            ?.let { error = it }
                                        if (result.session != null) {
                                            onSwitchSession(result.session, result.promptDraft)
                                        } else {
                                            result.promptDraft?.takeIf { it.isNotBlank() }
                                                ?.let { draft = it }
                                        }
                                    }.onFailure { error = it.message }
                                }
                            }) { Text(option.label) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { commandSelect = null }) { Text("取消") }
                },
            )
        }
        SlashCommandHints(
            query = draft,
            commands = commands,
            onPick = { draft = "/${it.name} " },
        )
        if (showModels) {
            ModelPickerDialog(
                models = models,
                currentKey = status.modelLabel,
                onDismiss = { showModels = false },
                onPick = { model ->
                    showModels = false
                    scope.launch {
                        runCatching { client.chatSetModel(session, model.provider, model.id) }
                            .onFailure { error = it.message }
                    }
                },
            )
        }
        if (showThinking) {
            ThinkingLevelPickerDialog(
                levels = thinkingLevels,
                current = status.thinkingLevel,
                onDismiss = { showThinking = false },
                onPick = { level ->
                    showThinking = false
                    scope.launch {
                        runCatching { client.chatSetThinkingLevel(session, level) }
                            .onFailure { error = it.message }
                    }
                },
            )
        }
        attachment?.let { pending ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "附件：${pending.name}" +
                        if (pending.isInlineImage) "（图片直发）" else "（保存到工作区后引用）",
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { attachment = null }) { Text("移除") }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { pickAttachment.launch("*/*") }, enabled = !sending) { Text("附件") }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("消息") },
                enabled = !sending,
                modifier = Modifier.weight(1f),
                maxLines = 6,
            )
            Button(
                enabled = (draft.isNotBlank() || attachment != null) && !sending,
                onClick = {
                    val text = draft.trim()
                    val sentAttachment = attachment
                    if (text.startsWith("/") && sentAttachment != null) {
                        // スラッシュコマンドは添付を受け付けない。黙って捨てず明示する。
                        error = "斜杠命令不能带附件，请先移除附件或改发普通消息"
                        return@Button
                    }
                    draft = ""
                    attachment = null
                    sending = true
                    scope.launch {
                        runCatching {
                            when {
                                text.startsWith("/") -> {
                                    val result = client.chatRunCommand(session, text)
                                    result.message?.takeIf { it.isNotBlank() }?.let { error = it }
                                    if (result.type == "select" && result.requestId != null) {
                                        commandSelect = result
                                    }
                                    if (result.session != null) {
                                        onSwitchSession(result.session, result.promptDraft)
                                    } else {
                                        result.promptDraft?.takeIf { it.isNotBlank() }?.let { draft = it }
                                    }
                                }
                                sentAttachment == null -> client.prompt(session, text)
                                sentAttachment.isInlineImage -> client.prompt(
                                    session, text,
                                    attachments = org.json.JSONArray()
                                        .put(sentAttachment.toJson("image")),
                                )
                                else -> {
                                    // 一般ファイルは saveAttachments で保存し、
                                    // 戻り値の path を @path で本文に参照する（上流の流儀）。
                                    val saved = client.saveAttachments(
                                        session,
                                        org.json.JSONArray()
                                            .put(sentAttachment.toJson("file")),
                                    )
                                    require(saved.isNotEmpty()) {
                                        "附件保存失败：服务端未返回路径"
                                    }
                                    val references = saved.joinToString(" ") { file ->
                                        if (file.path.contains(' ')) "@\"${file.path}\""
                                        else "@${file.path}"
                                    }
                                    client.prompt(
                                        session,
                                        if (text.isBlank()) references
                                        else "$text\n\n$references",
                                    )
                                }
                            }
                        }.onFailure {
                            // 明確なサーバー拒否（4xx）と結果不明を区別する。
                            val message = it.message ?: "发送失败"
                            error = if (Regex("HTTP 4\\d\\d").containsMatchIn(message) ||
                                message.contains("附件保存失败")
                            ) {
                                "发送被服务端拒绝：$message"
                            } else {
                                "发送结果不确定：$message。重发前请先确认历史"
                            }
                            if (draft.isBlank()) draft = text
                            if (attachment == null) attachment = sentAttachment
                        }
                        sending = false
                    }
                },
            ) { Text("发送") }
        }
    }
}

/** 送信待ちの添付。inline 画像かどうかは上流の対応形式・サイズ上限で判定する。 */
private data class PendingAttachment(
    val name: String,
    val mimeType: String,
    val base64: String,
) {
    /** 上流 SUPPORTED_IMAGE_MIME_TYPES かつ base64 4.5MB 以内なら prompt へ直接載せられる。 */
    val isInlineImage: Boolean
        get() = mimeType in INLINE_IMAGE_MIME_TYPES &&
            base64.length <= MAX_INLINE_IMAGE_BASE64_BYTES

    fun toJson(kind: String): JSONObject = JSONObject()
        .put("kind", kind)
        .put("mimeType", mimeType)
        .put("data", base64)
        .put("name", name)
}

private val INLINE_IMAGE_MIME_TYPES =
    setOf("image/jpeg", "image/png", "image/gif", "image/webp")

// 上流 MAX_INLINE_IMAGE_BASE64_BYTES（4.5MB）。
private const val MAX_INLINE_IMAGE_BASE64_BYTES = 4718592

private const val MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024

// 同期前のイベントバッファ上限。超過したら再接続して再同期する。
private const val MAX_BUFFERED_EVENTS = 1000

private fun queryDisplayName(
    resolver: android.content.ContentResolver,
    uri: android.net.Uri,
): String? = runCatching {
    resolver.query(
        uri,
        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
        null, null, null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

/**
 * message.end の最終メッセージでストリーミング行を校正する。
 * assistant は streamId 一致行を置換（無ければ末尾の assistant 行）、
 * toolResult は toolCallId 一致行を置換する。空の最終形は途中行を取り除く。
 */
private fun applyFinalMessage(messages: MutableList<ChatMessage>, raw: JSONObject) {
    val streamId = raw.optString("streamId").ifBlank { null }
    val parsed = PiWebClient.parseMessage(raw)
    if (parsed.role == "toolResult") {
        val toolCallId = raw.optString("toolCallId").ifBlank { null }
        val finished = parsed.copy(streamId = toolCallId)
        val index = if (toolCallId == null) -1 else
            messages.indexOfLast { it.streamId == toolCallId }
        if (index >= 0) {
            messages[index] = finished
        } else if (finished.parts.isNotEmpty()) {
            messages += finished
        }
        return
    }
    // ツール呼び出しは tool.start 行で表示済みのため最終形からは除く（上流 withoutToolCalls）。
    val parts = if (parsed.role == "assistant") {
        parsed.parts.filter { it.kind != PartKind.TOOL_CALL }
    } else {
        parsed.parts
    }
    if (parts.isEmpty()) {
        if (streamId != null) {
            messages.removeAll { it.role == "assistant" && it.streamId == streamId }
        }
        return
    }
    val finished = parsed.copy(parts = parts, streamId = streamId)
    if (parsed.role != "assistant") {
        // user 等は assistant 行を置換しない。同一内容の直近行があれば重複とみなす。
        val entryId = parsed.entryId
        val index = if (entryId != null) {
            messages.indexOfLast { it.entryId == entryId }
        } else {
            // entryId 無しの回显は直近の同ロール・同文行を正式行で置換する。
            val text = parts.joinToString("") { it.text }
            val last = messages.lastOrNull()
            if (last != null && last.role == parsed.role && last.entryId == null &&
                last.parts.joinToString("") { it.text } == text
            ) messages.lastIndex else -1
        }
        if (index >= 0) messages[index] = finished else messages += finished
        return
    }
    val index = when {
        streamId != null -> messages.indexOfLast {
            it.role == "assistant" && it.streamId == streamId
        }
        messages.lastOrNull()?.role == "assistant" -> messages.lastIndex
        else -> -1
    }
    if (index >= 0) messages[index] = finished else messages += finished
}

private fun appendDelta(
    messages: MutableList<ChatMessage>,
    kind: PartKind,
    text: String,
    streamId: String?,
) {
    if (text.isEmpty()) return
    var index = if (streamId != null) {
        messages.indexOfLast { it.role == "assistant" && it.streamId == streamId }
    } else {
        -1
    }
    if (index < 0 && messages.lastOrNull()?.role == "assistant" &&
        (streamId == null || messages.last().streamId == null)
    ) {
        // streamId 無しの途中行（assistant.start 等）を引き継ぐ。
        index = messages.lastIndex
    }
    if (index >= 0) {
        val message = messages[index]
        val lastPart = message.parts.lastOrNull()
        val newParts = if (lastPart != null && lastPart.kind == kind) {
            message.parts.dropLast(1) + lastPart.copy(text = lastPart.text + text)
        } else {
            message.parts + ChatPart(kind, text)
        }
        messages[index] = message.copy(
            parts = newParts,
            streamId = streamId ?: message.streamId,
        )
    } else {
        messages += ChatMessage(
            "assistant",
            listOf(ChatPart(kind, text)),
            streamId = streamId,
        )
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == "user"
    if (isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                modifier = Modifier.fillMaxWidth(0.85f),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    for (part in message.parts) MarkdownText(part.text)
                }
            }
        }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            when (message.role) {
                "assistant" -> "Pi"
                "toolResult", "tool" -> "工具"
                else -> message.role
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        for (part in message.parts) {
            when (part.kind) {
                PartKind.THINKING -> Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                ) {
                    Text(
                        part.text,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                PartKind.TOOL_CALL, PartKind.TOOL_RESULT -> Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            part.toolName ?: "tool",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        var expanded by remember { mutableStateOf(false) }
                        Text(
                            part.text,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 6,
                            modifier = Modifier.clickable { expanded = !expanded },
                        )
                        if (!expanded && part.text.lines().size > 6) {
                            Text("展开全部", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                else -> MarkdownText(part.text)
            }
        }
    }
}
