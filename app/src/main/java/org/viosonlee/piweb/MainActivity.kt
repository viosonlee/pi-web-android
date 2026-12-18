package org.viosonlee.piweb

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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

/** Accepts an entry link, a bare token, or a full pi_auth cookie; returns the Cookie header value. */
private fun normalizeCookie(input: String): String {
    val trimmed = input.trim()
    val token = Regex("[0-9a-fA-F]{64}").find(trimmed)?.value
    return if (token != null) "pi_auth=$token" else trimmed
}

/** If the auth field holds an entry link and the URL field is empty, derive the base URL from it. */
private fun normalizeBaseUrl(baseUrl: String, authInput: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    if (trimmed.isNotBlank()) return trimmed
    val match = Regex("https?://[^/\\s]+").find(authInput.trim())
    return match?.value ?: trimmed
}

private sealed interface Screen {
    data object Settings : Screen
    data object Projects : Screen
    data class Sessions(val project: Project, val workspace: Workspace) : Screen
    data class Chat(val session: SessionInfo) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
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
                cookie = prefs.getString("cookie", "") ?: "",
            ),
        )
    }
    var screen by remember {
        mutableStateOf<Screen>(if (profile.baseUrl.isBlank()) Screen.Settings else Screen.Projects)
    }
    val client = remember(profile) { PiWebClient(profile) }

    when (val current = screen) {
        Screen.Settings -> SettingsScreen(
            initial = profile,
            onSave = { saved ->
                prefs.edit()
                    .putString("name", saved.name)
                    .putString("baseUrl", saved.baseUrl)
                    .putString("cookie", saved.cookie)
                    .apply()
                profile = saved
                screen = Screen.Projects
            },
        )
        Screen.Projects -> ProjectsScreen(
            client = client,
            serverName = profile.name.ifBlank { profile.baseUrl },
            onOpenSettings = { screen = Screen.Settings },
            onOpenWorkspace = { project, workspace -> screen = Screen.Sessions(project, workspace) },
        )
        is Screen.Sessions -> SessionsScreen(
            client = client,
            project = current.project,
            workspace = current.workspace,
            onBack = { screen = Screen.Projects },
            onOpenSession = { screen = Screen.Chat(it) },
        )
        is Screen.Chat -> ChatScreen(
            client = client,
            session = current.session,
            onBack = { screen = Screen.Projects },
        )
    }
}

@Composable
private fun SettingsScreen(initial: ServerProfile, onSave: (ServerProfile) -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var cookie by remember { mutableStateOf(initial.cookie) }
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("PI WEB サーバー設定", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "pi-web の HTTPS 入口を指定します。認証欄には入口リンク全体、" +
                "令牌のみ、pi_auth=令牌 のいずれを貼っても自動で整えます。",
            fontSize = 13.sp,
        )
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("表示名（例: 平板 / arm-main）") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("ベース URL（例: https://pi.example.org）") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = cookie, onValueChange = { cookie = it },
            label = { Text("入口リンク / 令牌 / pi_auth=令牌") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSave(
                    ServerProfile(
                        name.trim(),
                        normalizeBaseUrl(baseUrl, cookie),
                        normalizeCookie(cookie),
                    ),
                )
            },
            enabled = baseUrl.isNotBlank() || cookie.contains("://"),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存して接続") }
    }
}

@Composable
private fun ProjectsScreen(
    client: PiWebClient,
    serverName: String,
    onOpenSettings: () -> Unit,
    onOpenWorkspace: (Project, Workspace) -> Unit,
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
                Text("プロジェクト", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(serverName, fontSize = 12.sp)
            }
            TextButton(onClick = { reloadKey++ }) { Text("更新") }
            TextButton(onClick = onOpenSettings) { Text("設定") }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text("接続エラー: $error", color = MaterialTheme.colorScheme.error)
            rows.isEmpty() -> Text("プロジェクトがありません。Web 版で追加してください。")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows) { (project, workspace) ->
                    Card(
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
            TextButton(onClick = onBack) { Text("← 戻る") }
            Column(modifier = Modifier.weight(1f)) {
                Text(project.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(workspace.path, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Button(onClick = {
                scope.launch {
                    runCatching { client.startSession(workspace.path) }
                        .onSuccess(onOpenSession)
                        .onFailure { error = it.message }
                }
            }) { Text("新規") }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text("エラー: $error", color = MaterialTheme.colorScheme.error)
            sessions.isEmpty() -> Text("セッションがありません。「新規」で開始できます。")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sessions) { session ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenSession(session) },
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(session.title, fontWeight = FontWeight.Bold, maxLines = 2)
                            Text(
                                "${session.messageCount} 件 · ${session.modified.take(16).replace('T', ' ')}",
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

    fun applyEvent(event: JSONObject) {
        val seq = event.optLong("seq", 0)
        if (seq in 1..watermark) return
        if (seq > watermark) watermark = seq
        when (event.optString("type")) {
            "message.append", "assistant.start" -> {
                event.optJSONObject("message")?.let { messages += PiWebClient.parseMessage(it) }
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
        val job = scope.launch {
            try {
                val snapshot = client.transcriptSnapshot(session)
                messages.clear()
                messages += snapshot.messages
                snapshot.partial?.let { messages += it }
                status = snapshot.status
                watermark = snapshot.seq
                socket = client.sessionEvents(
                    session,
                    onEvent = { event -> scope.launch { applyEvent(event) } },
                    onClosed = { reason -> scope.launch { error = "接続切断: $reason（戻って開き直すと再同期します）" } },
                )
            } catch (e: Exception) {
                error = e.message
            }
        }
        onDispose {
            job.cancel()
            socket?.close(1000, "leave")
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 戻る") }
            Column(modifier = Modifier.weight(1f)) {
                Text(session.title, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    listOfNotNull(
                        status.modelLabel,
                        status.thinkingLevel?.let { "thinking: $it" },
                        if (status.isStreaming) "実行中" else null,
                    ).joinToString(" · "),
                    fontSize = 11.sp,
                )
            }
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
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("メッセージ") },
                modifier = Modifier.weight(1f),
                maxLines = 6,
            )
            Button(
                enabled = draft.isNotBlank() && !sending,
                onClick = {
                    val text = draft.trim()
                    draft = ""
                    sending = true
                    scope.launch {
                        runCatching { client.prompt(session, text) }
                            .onFailure {
                                error = "送信結果が不確実です: ${it.message}。再送前に履歴を確認してください"
                                draft = text
                            }
                        sending = false
                    }
                },
            ) { Text("送信") }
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
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            when (message.role) {
                "user" -> "あなた"
                "assistant" -> "Pi"
                "toolResult", "tool" -> "ツール"
                else -> message.role
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
        )
        for (part in message.parts) {
            when (part.kind) {
                PartKind.THINKING -> Text(
                    part.text,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                )
                PartKind.TOOL_CALL -> Text(
                    "⚙ ${part.toolName ?: "tool"}\n${part.text}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                )
                PartKind.TOOL_RESULT -> Text(
                    part.text.take(4000),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                )
                else -> Text(part.text, fontSize = 15.sp)
            }
        }
    }
}
