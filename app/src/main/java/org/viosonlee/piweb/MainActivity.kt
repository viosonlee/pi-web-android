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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
    val token = Regex("[0-9a-fA-F]{64}").findAll(compact).lastOrNull()?.value
    return if (token != null) "pi_auth=$token" else compact
}

/** If the auth field holds an entry link and the URL field is empty, derive the base URL from it. */
private fun normalizeBaseUrl(baseUrl: String, authInput: String): String {
    val compact = baseUrl.replace(Regex("\\s+"), "")
    val origin = Regex("https?://[^/]+").find(compact)?.value
    if (origin != null) return origin
    val match = Regex("https?://[^/]+").find(authInput.replace(Regex("\\s+"), ""))
    return match?.value ?: compact.trimEnd('/')
}

private sealed interface Screen {
    data object Settings : Screen
    data object Projects : Screen
    data class Sessions(val project: Project, val workspace: Workspace) : Screen
    data class Chat(val session: SessionInfo, val project: Project, val workspace: Workspace) : Screen
    data class Files(val project: Project, val workspace: Workspace) : Screen
    data class Terminal(val project: Project, val workspace: Workspace) : Screen
    data object Manage : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            org.viosonlee.piweb.ui.PiWebTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PiWebApp(this)
                }
            }
        }
    }
}

@Composable
private fun PiWebApp(context: Context) {
    val prefs = remember { context.getSharedPreferences("servers", Context.MODE_PRIVATE) }
    var profile by remember {
        mutableStateOf(
            ServerProfile(
                name = prefs.getString("name", "") ?: "",
                baseUrl = prefs.getString("baseUrl", "") ?: "",
                cookie = org.viosonlee.piweb.api.SecureStore.decrypt(prefs.getString("cookie", "") ?: ""),
            ),
        )
    }
    var savedProfiles by remember {
        mutableStateOf(loadProfiles(prefs, profile))
    }
    var screen by remember {
        mutableStateOf<Screen>(if (profile.baseUrl.isBlank()) Screen.Settings else Screen.Projects)
    }
    val client = remember(profile) { PiWebClient(profile) }
    AutoUpdateCheck()

    when (val current = screen) {
        Screen.Settings -> SettingsScreen(
            initial = profile,
            savedProfiles = savedProfiles,
            onSwitch = { chosen ->
                profile = chosen
                persistProfile(prefs, chosen)
                screen = Screen.Projects
            },
            onDelete = { target ->
                savedProfiles = savedProfiles.filter { it.baseUrl != target.baseUrl }
                persistProfiles(prefs, savedProfiles)
            },
            onSave = { saved ->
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
        is Screen.Chat -> ChatScreen(
            client = client,
            session = current.session,
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
        )
    }
}

private fun loadProfiles(
    prefs: android.content.SharedPreferences,
    current: ServerProfile,
): List<ServerProfile> {
    val raw = prefs.getString("profiles", null)
    val list = mutableListOf<ServerProfile>()
    if (raw != null) {
        runCatching {
            val array = org.json.JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list += ServerProfile(o.optString("name"), o.optString("baseUrl"), org.viosonlee.piweb.api.SecureStore.decrypt(o.optString("cookie")))
            }
        }
    }
    if (current.baseUrl.isNotBlank() && list.none { it.baseUrl == current.baseUrl }) list += current
    return list
}

private fun persistProfiles(prefs: android.content.SharedPreferences, profiles: List<ServerProfile>) {
    val array = org.json.JSONArray()
    for (profile in profiles) {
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
    onSwitch: (ServerProfile) -> Unit,
    onDelete: (ServerProfile) -> Unit,
    onSave: (ServerProfile) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var cookie by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("PI WEB 服务器设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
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
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSave(
                    ServerProfile(
                        name.trim(),
                        normalizeBaseUrl(baseUrl, cookie),
                        normalizeCookie(cookie + baseUrl),
                    ),
                )
            },
            enabled = Regex("[0-9a-fA-F]{64}").containsMatchIn((cookie + baseUrl).replace(Regex("\\s+"), "")),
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
private fun ChatScreen(client: PiWebClient, session: SessionInfo, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var status by remember { mutableStateOf(SessionStatus(false, false, null, null)) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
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
    var attachment by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var attachmentName by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickAttachment = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val resolver = context.contentResolver
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val bytes = resolver.openInputStream(uri)?.readBytes()
                        ?: throw IllegalStateException("无法读取文件")
                    require(bytes.size <= 10 * 1024 * 1024) { "附件超过 10MB" }
                    val name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
                    attachment = org.json.JSONObject()
                        .put("kind", if (mime.startsWith("image/")) "image" else "file")
                        .put("mimeType", mime)
                        .put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                        .put("name", name)
                    attachmentName = name
                }.onFailure { error = it.message }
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
                    messages += PiWebClient.parseMessage(raw)
                    raw.optJSONObject("details")?.let { details ->
                        parseAskRequest(details)?.let { askRequest = it }
                    }
                }
            }
            "dialog.opened", "dialog.closed" -> scope.launch {
                runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
            }
            "assistant.delta" -> appendDelta(messages, PartKind.TEXT, event.optString("text"))
            "assistant.thinking.delta" -> appendDelta(messages, PartKind.THINKING, event.optString("text"))
            "tool.start" -> messages += ChatMessage(
                "tool",
                listOf(ChatPart(PartKind.TOOL_CALL, event.optString("summary"), event.optString("toolName"))),
            )
            "tool.end" -> messages += ChatMessage(
                "tool",
                listOf(ChatPart(PartKind.TOOL_RESULT, event.optString("text"), event.optString("toolName"))),
            )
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
        // 先建 WS 缓冲事件，再取快照，避免快照与订阅之间的事件丢失；断线自动重连并重新同步
        fun connect(attempt: Int) {
            val buffered = mutableListOf<JSONObject>()
            var live = false
            socket = client.sessionEvents(
                session,
                onEvent = { event ->
                    scope.launch {
                        if (live) applyEvent(event) else buffered += event
                    }
                },
                onClosed = { reason ->
                    scope.launch {
                        if (!disposed) {
                            error = "连接断开，正在自动重连…"
                            kotlinx.coroutines.delay(minOf(1000L * (1 shl minOf(attempt, 4)), 15000L))
                            if (!disposed) connect(attempt + 1)
                        }
                    }
                },
            )
            scope.launch {
                try {
                    val snapshot = client.transcriptSnapshot(session)
                    messages.clear()
                    messages += snapshot.messages
                    snapshot.partial?.let { messages += it }
                    status = snapshot.status
                    watermark = snapshot.seq
                    error = null
                    live = true
                    buffered.filter { it.optLong("seq", 0) > snapshot.seq }
                        .sortedBy { it.optLong("seq", 0) }
                        .forEach { applyEvent(it) }
                    buffered.clear()
                } catch (e: Exception) {
                    error = e.message
                }
            }
        }
        connect(0)
        onDispose {
            disposed = true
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
                        runCatching { client.chatAnswerDialog(session, dialog.dialogId, value) }
                        runCatching { pendingDialogs = client.chatStatus(session).pendingDialogs }
                    }
                },
                onCancel = {
                    scope.launch {
                        runCatching { client.chatCancelDialog(session, dialog.dialogId) }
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
                            .onSuccess { askRequest = null }
                            .onFailure { error = it.message }
                    }
                },
                onCancel = {
                    scope.launch {
                        runCatching { client.chatCancelAsk(session, ask.askId) }
                        askRequest = null
                    }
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
        attachmentName?.let { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("附件：$name", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { attachment = null; attachmentName = null }) { Text("移除") }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { pickAttachment.launch("*/*") }) { Text("附件") }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("消息") },
                modifier = Modifier.weight(1f),
                maxLines = 6,
            )
            Button(
                enabled = draft.isNotBlank() && !sending,
                onClick = {
                    val text = draft.trim()
                    draft = ""
                    val sentAttachment = attachment
                    attachment = null
                    attachmentName = null
                    sending = true
                    scope.launch {
                        runCatching {
                            if (text.startsWith("/")) client.chatRunCommand(session, text)
                            else client.prompt(
                                session, text,
                                attachments = sentAttachment?.let { org.json.JSONArray().put(it) },
                            )
                        }
                            .onFailure {
                                error = "发送结果不确定：${it.message}。重发前请先确认历史"
                                draft = text
                            }
                        sending = false
                    }
                },
            ) { Text("发送") }
        }
    }
}

private fun appendDelta(messages: MutableList<ChatMessage>, kind: PartKind, text: String) {
    if (text.isEmpty()) return
    val last = messages.lastOrNull()
    if (last != null && last.role == "assistant") {
        val lastPart = last.parts.lastOrNull()
        val newParts = if (lastPart != null && lastPart.kind == kind) {
            last.parts.dropLast(1) + lastPart.copy(text = lastPart.text + text)
        } else {
            last.parts + ChatPart(kind, text)
        }
        messages[messages.size - 1] = last.copy(parts = newParts)
    } else {
        messages += ChatMessage("assistant", listOf(ChatPart(kind, text)))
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
