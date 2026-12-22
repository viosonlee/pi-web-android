package org.viosonlee.piweb

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.WebSocket
import org.json.JSONObject
import org.viosonlee.piweb.api.canOpenScopedWorkspace
import org.viosonlee.piweb.api.AskRequestInfo
import org.viosonlee.piweb.api.shell
import org.viosonlee.piweb.api.shellEvent
import org.viosonlee.piweb.api.isShellInput
import org.viosonlee.piweb.api.ChatMessage
import org.viosonlee.piweb.api.ChatPart
import org.viosonlee.piweb.api.CommandResultInfo
import org.viosonlee.piweb.api.LOCAL_MACHINE_ID
import org.viosonlee.piweb.api.MachineInfo
import org.viosonlee.piweb.api.ModelInfo
import org.viosonlee.piweb.api.PartKind
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.hasCurrentRemovalExecution
import org.viosonlee.piweb.api.verifiedRemovalExecution
import org.viosonlee.piweb.api.removalHistory
import org.viosonlee.piweb.api.pending
import org.viosonlee.piweb.api.WorkspaceRemovalRun
import org.viosonlee.piweb.api.WorkspaceRemovalStatus
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.api.SessionStatus
import org.viosonlee.piweb.api.SessionTreeSnapshot
import org.viosonlee.piweb.api.SlashCommandInfo
import org.viosonlee.piweb.api.ScheduledConversationRef
import org.viosonlee.piweb.api.TranscriptHistoryPage
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.api.mergeFreshTail
import org.viosonlee.piweb.api.prependEarlier
import org.viosonlee.piweb.api.ResolvedScheduledConversation
import org.viosonlee.piweb.api.resolveScopedConversation
import org.viosonlee.piweb.ui.TranscriptViewport
import org.viosonlee.piweb.ui.restoreTranscriptRow
import org.viosonlee.piweb.api.chatAnswerDialog
import org.viosonlee.piweb.api.chatCancelAsk
import org.viosonlee.piweb.api.chatCancelDialog
import org.viosonlee.piweb.api.chatCommands
import org.viosonlee.piweb.api.chatForkTree
import org.viosonlee.piweb.api.chatModels
import org.viosonlee.piweb.api.chatNavigateTree
import org.viosonlee.piweb.api.chatRespondToCommand
import org.viosonlee.piweb.api.chatRunCommand
import org.viosonlee.piweb.api.chatSetModel
import org.viosonlee.piweb.api.chatSetThinkingLevel
import org.viosonlee.piweb.api.chatSubmitAsk
import org.viosonlee.piweb.api.chatThinkingLevels
import org.viosonlee.piweb.api.machines
import org.viosonlee.piweb.api.parseAskRequest
import org.viosonlee.piweb.api.parsePendingDialog
import org.viosonlee.piweb.ui.*

/** Accepts an entry link, a bare token, or a full pi_auth cookie; returns the Cookie header value. */
internal fun normalizeCookie(input: String): String {
    // 貼り付け時の改行・空白混入に耐えるよう、空白を除去してから令牌を探す
    val compact = input.replace(Regex("\\s+"), "")
    val named = Regex("(?<![A-Za-z0-9_])pi_auth=([0-9a-fA-F]{64})(?![0-9a-fA-F])").find(compact)?.groupValues?.get(1)
    val token = named ?: Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{64}(?![0-9a-fA-F])").findAll(compact).lastOrNull()?.value
    return if (token != null) "pi_auth=$token" else ""
}

/** A token-bearing link owns its destination. Never fall back to the previous server for a malformed link. */
internal fun normalizeBaseUrl(baseUrl: String, authInput: String): String {
    val auth = authInput.replace(Regex("\\s+"), "")
    val link = Regex("https?://", RegexOption.IGNORE_CASE)
    val useAuth = (auth.contains("://") || auth.startsWith("http", ignoreCase = true)) && normalizeCookie(auth).isNotBlank()
    val source = if (useAuth) auth else baseUrl.trim()
    if (link.findAll(source).count() != 1) return ""
    val url = source.substring(link.find(source)!!.range.first).toHttpUrlOrNull() ?: return ""
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return ""
    // A gateway entry path may itself contain the secret. Preserve only explicit, token-free base paths.
    val base = url.newBuilder().query(null).fragment(null)
    if (useAuth || normalizeCookie(source).isNotEmpty()) base.encodedPath("/")
    return base.build().toString().trimEnd('/')
}

private fun isValidBaseUrl(url: String): Boolean {
    val parsed = okhttp3.HttpUrl.Companion.run { url.toHttpUrlOrNull() } ?: return false
    return (parsed.scheme == "http" || parsed.scheme == "https") && parsed.host.isNotBlank()
}

private enum class UpdateMode { Startup, Manual }

private sealed interface Screen {
    data object Settings : Screen
    data object Projects : Screen
    data class Sessions(val project: Project, val workspace: Workspace) : Screen
    data class Chat(
        val session: SessionInfo, val project: Project, val workspace: Workspace,
        val initialDraft: String = "", val catalogSession: Boolean = true,
    ) : Screen
    data class Files(
        val project: Project, val workspace: Workspace,
        val initialLocation: RememberedFileLocation? = null, val latestLocation: RememberedFileLocation? = initialLocation,
    ) : Screen
    data class Git(
        val project: Project, val workspace: Workspace,
        val initialDiff: RememberedGitChange? = null, val latestDiff: RememberedGitChange? = initialDiff,
    ) : Screen
    data class Terminal(
        val project: Project, val workspace: Workspace,
        val initialTerminal: String? = null, val lastTerminal: String? = initialTerminal,
    ) : Screen
    data object Manage : Screen
}

class MainActivity : ComponentActivity() {
    private var destination by mutableStateOf<CompletionTarget?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        destination = consumeCompletion(this, intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        destination = consumeCompletion(this, intent)
        setContent {
            PiWebTheme {
                Surface(modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                    PiWebApp(this, destination) { destination = null }
                }
            }
        }
    }
}

@Composable
private fun PiWebApp(context: Context, destination: CompletionTarget?, consumed: () -> Unit) {
    val prefs = remember { context.getSharedPreferences("servers", Context.MODE_PRIVATE) }
    // 起動時に現在分と保存済み全サーバーの Cookie を読み、旧平文は暗号化して回書きする。
    val loaded = remember { loadAndMigrateProfiles(prefs) }
    val profileScope = rememberCoroutineScope()
    var selectedProfile by remember { mutableStateOf(loaded.current) }
    val profile = selectedProfile?.profile ?: ServerProfile("", "", "")
    val currentCredentialOk = selectedProfile?.credential?.canConnect == true
    var savedProfiles by remember { mutableStateOf(loaded.savedProfiles) }
    var authError by remember { mutableStateOf(loaded.error) }
    var profileBusy by remember { mutableStateOf(false) }
    var screen by remember {
        mutableStateOf<Screen>(if (currentCredentialOk) Screen.Projects else Screen.Settings)
    }

    // Give legacy profiles a local bookmark namespace without requiring a new login.
    // No server request; typed metadata is published only after a successful disk commit.
    LaunchedEffect(prefs) {
        if (profileBusy || savedProfiles.none { it.credential.canConnect && it.readingIncarnation == null }) return@LaunchedEffect
        profileBusy = true
        try {
            val rebound = withContext(Dispatchers.IO) { loadAndMigrateProfiles(prefs, allocateReadingIds = true) }
            selectedProfile = rebound.current
            savedProfiles = rebound.savedProfiles
            if (authError == null && rebound.error != null) authError = rebound.error
        } finally {
            profileBusy = false
        }
    }

    fun changeProfiles(
        next: List<SavedServerProfile>,
        selected: SavedServerProfile?,
        connect: Boolean,
        minted: Set<java.util.UUID> = emptySet(),
    ) {
        if (profileBusy || (connect && (selected == null || !selected.credential.canConnect))) return
        profileBusy = true
        authError = null
        profileScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(persistServerProfiles(prefs, next, selected, minted)) { "保存服务器设置失败，请重试" }
                }
                savedProfiles = next
                selectedProfile = selected
                if (connect) screen = Screen.Projects
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                authError = "保存服务器设置失败，请重试"
            } finally {
                profileBusy = false
            }
        }
    }

    val gateway = remember(profile) { PiWebClient(profile) }
    var machineId by remember(gateway) { mutableStateOf(LOCAL_MACHINE_ID) }
    val client = remember(gateway, machineId) { gateway.forMachine(machineId) }
    var navigationState by rememberSaveable { mutableStateOf("") }
    val navigation = remember(navigationState) { NavigationTaskRegistry.decode(navigationState) ?: NavigationTaskRegistry.empty() }
    val navigationOwner = selectedProfile?.readingIncarnation?.takeIf { currentCredentialOk }
    var initialNavigationTried by remember(gateway, navigationOwner) { mutableStateOf(false) }
    val navigationRequests = remember { UiRequestEpoch() }
    val currentGateway by rememberUpdatedState(gateway)
    val currentDestination by rememberUpdatedState(destination)
    var navigationJob by remember { mutableStateOf<Job?>(null) }
    var navigationNotice by remember(gateway) { mutableStateOf<String?>(null) }

    fun stopNavigationRestore() {
        navigationRequests.advance()
        navigationJob?.cancel()
        navigationJob = null
    }

    fun restoreMachine(selection: MachineNavigationSelection, owner: java.util.UUID) {
        stopNavigationRestore()
        navigationNotice = null
        val generation = navigationRequests.advance()
        val chosenMachine = selection.machine
        val priorMachine = machineId
        val candidate = {
            navigationRequests.current(generation) && selectedProfile?.readingIncarnation == owner &&
                currentGateway === gateway && (machineId == priorMachine || machineId == chosenMachine) &&
                screen == Screen.Projects && currentDestination == null
        }
        val job = profileScope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!candidate()) return@launch
                // A saved machine ID is not authority to query an unregistered remote.
                if (chosenMachine != LOCAL_MACHINE_ID &&
                    gateway.machines().none { it.id == chosenMachine && it.kind == "remote" }) {
                    if (candidate()) {
                        machineId = LOCAL_MACHINE_ID
                        navigationNotice = "上次的机器已不可用"
                    }
                    return@launch
                }
                ensureActive()
                if (!candidate()) return@launch
                machineId = chosenMachine
                val result = gateway.forMachine(chosenMachine).verifyMachineNavigation(selection)
                ensureActive()
                if (!candidate()) return@launch
                when (result) {
                    MachineNavigationVerification.Missing -> navigationNotice = "找不到上次的工作区"
                    is MachineNavigationVerification.Verified -> {
                        screen = when (result.landing) {
                            NavigationLanding.Sessions -> Screen.Sessions(result.project, result.workspace)
                            NavigationLanding.Chat -> Screen.Chat(checkNotNull(result.session), result.project, result.workspace)
                            NavigationLanding.Files -> Screen.Files(result.project, result.workspace, initialLocation = result.files)
                            NavigationLanding.Terminal -> {
                                val terminal = result.terminalId
                                if (terminal == null) {
                                    android.widget.Toast.makeText(context, "已回到工作区，请重新选择终端", android.widget.Toast.LENGTH_SHORT).show()
                                    Screen.Sessions(result.project, result.workspace)
                                } else Screen.Terminal(result.project, result.workspace, initialTerminal = terminal)
                            }
                            NavigationLanding.Git -> Screen.Git(result.project, result.workspace, initialDiff = result.git)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (candidate()) navigationNotice = "暂时无法核对上次的工作区"
            } finally {
                if (navigationRequests.current(generation)) navigationJob = null
            }
        }
        navigationJob = job
        job.start()
    }

    LaunchedEffect(gateway, navigationOwner, destination) {
        val owner = navigationOwner ?: return@LaunchedEffect
        if (destination != null) {
            initialNavigationTried = true
            stopNavigationRestore()
            return@LaunchedEffect
        }
        if (!initialNavigationTried) {
            initialNavigationTried = true
            if (screen == Screen.Projects) navigation.active(owner)?.let { restoreMachine(it, owner) }
        }
    }

    fun recordNavigation(owner: java.util.UUID?, selection: MachineNavigationSelection) {
        if (owner == null || selectedProfile?.readingIncarnation != owner || currentGateway !== gateway ||
            machineId != selection.machine || client.defaultMachineId != selection.machine) return
        val currentRecord = NavigationTaskRegistry.decode(navigationState) ?: NavigationTaskRegistry.empty()
        val updated = currentRecord.remember(owner, selection).encode()
        if (updated != navigationState) navigationState = updated
    }

    val renderedScreen = screen
    val rememberedRoute = when (val current = renderedScreen) {
        is Screen.Sessions -> MachineNavigationSelection(machineId, current.project.id, current.workspace.id, NavigationLanding.Sessions)
        is Screen.Chat -> if (current.catalogSession) MachineNavigationSelection(machineId, current.project.id,
            current.workspace.id, NavigationLanding.Chat, current.session.id) else null
        is Screen.Files -> MachineNavigationSelection(machineId, current.project.id, current.workspace.id,
            NavigationLanding.Files, files = current.latestLocation)
        is Screen.Terminal -> MachineNavigationSelection(machineId, current.project.id, current.workspace.id,
            NavigationLanding.Terminal, terminal = current.lastTerminal)
        is Screen.Git -> MachineNavigationSelection(machineId, current.project.id, current.workspace.id,
            NavigationLanding.Git, git = current.latestDiff)
        else -> null
    }
    SideEffect {
        if (rememberedRoute != null && screen == renderedScreen) recordNavigation(navigationOwner, rememberedRoute)
    }

    var updates by remember { mutableStateOf<UpdateMode?>(UpdateMode.Startup) }
    var approvedResult by remember(destination) { mutableStateOf(false) }
    var resultError by remember { mutableStateOf<String?>(null) }
    val completionScope by androidx.compose.runtime.rememberUpdatedState(screen to machineId)
    destination?.takeUnless { profileBusy }?.let { target ->
        val current = screen
        val sameChat = current is Screen.Chat && profile.baseUrl == target.server &&
            machineId == target.machine && current.project.id == target.project && current.workspace.id == target.workspace &&
            current.session.id == target.session && current.session.cwd == target.cwd
        if (!sameChat && !approvedResult && (current is Screen.Chat || current is Screen.Files || current is Screen.Terminal)) {
            AlertDialog(
                onDismissRequest = consumed,
                title = { Text("打开任务结果？") },
                text = { Text("将离开当前页面，尚未保存的内容可能丢失。") },
                dismissButton = { TextButton(onClick = consumed) { Text("留在此页") } },
                confirmButton = { TextButton(onClick = { approvedResult = true }) { Text("查看会话") } },
            )
        } else {
            LaunchedEffect(target, gateway) {
                resultError = null
                if (!currentCredentialOk || profile.baseUrl != target.server) {
                    authError = "请先连接任务所在的服务器"
                    screen = Screen.Settings
                    consumed()
                    return@LaunchedEffect
                }
                val startedAt = completionScope
                try {
                    val resolved = gateway.forMachine(target.machine).resolveScopedConversation(
                        ScheduledConversationRef(target.machine, target.project, target.workspace, target.session), target.cwd,
                    )
                    ensureActive()
                    if (completionScope == startedAt) {
                        if (resolved == null) resultError = "找不到通知对应的工作区或会话。"
                        else {
                            machineId = target.machine
                            val openChat = startedAt.first as? Screen.Chat
                            screen = if (sameChat && openChat != null) {
                                // Same compose identity: update server state without replacing the draft.
                                openChat.copy(session = resolved.session, project = resolved.project, workspace = resolved.workspace, catalogSession = true)
                            } else Screen.Chat(resolved.session, resolved.project, resolved.workspace)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (completionScope == startedAt) resultError = "无法核实通知对应的会话，请检查服务器连接。"
                }
                consumed()
            }
            AlertDialog(
                onDismissRequest = consumed,
                title = { Text("正在核对任务会话…") },
                confirmButton = { TextButton(onClick = consumed) { Text("取消") } },
            )
        }
    }
    resultError?.let { message ->
        AlertDialog(
            onDismissRequest = { resultError = null },
            title = { Text("未打开任务结果") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { resultError = null }) { Text("确定") } },
        )
    }
    updates?.let { mode ->
        val current = screen as? Screen.Sessions
        val candidate = current?.let { UpdateWorkspace(profile.baseUrl, machineId, it.project.id, it.workspace.id) }
        key(mode, profile) {
            UpdateChecker(profile, mode == UpdateMode.Manual, candidate) { updates = null }
        }
    }
    androidx.activity.compose.BackHandler(enabled = screen !is Screen.Projects) {
        screen = when (val current = screen) {
            is Screen.Chat -> Screen.Sessions(current.project, current.workspace)
            is Screen.Files -> Screen.Sessions(current.project, current.workspace)
            is Screen.Terminal -> Screen.Sessions(current.project, current.workspace)
            is Screen.Git -> Screen.Sessions(current.project, current.workspace)
            Screen.Settings -> if (currentCredentialOk && !profileBusy) Screen.Projects else Screen.Settings
            else -> Screen.Projects
        }
    }

    when (val current = screen) {
        Screen.Settings -> SettingsScreen(
            initial = profile,
            onUpdates = { updates = UpdateMode.Manual },
            savedProfiles = savedProfiles,
            authError = authError,
            busy = profileBusy,
            onSwitch = { chosen -> changeProfiles(savedProfiles, chosen, connect = true) },
            onDelete = { target ->
                val next = savedProfiles.filter { it.baseUrl != target.baseUrl }
                changeProfiles(next, retainSelectedServerRow(next, selectedProfile), connect = false)
            },
            onSave = { saved ->
                val occupied = savedProfiles.mapNotNull { it.readingIncarnation }.toSet()
                val incarnation = List(4) { java.util.UUID.randomUUID() }.firstOrNull { it !in occupied }
                val entry = SavedServerProfile(saved.name, saved.baseUrl, ServerCredential.entered(saved.cookie), incarnation)
                val next = savedProfiles.filter { it.baseUrl != entry.baseUrl } + entry
                changeProfiles(next, entry, connect = true, minted = setOfNotNull(incarnation))
            },
        )
        Screen.Projects -> ProjectsScreen(
            gateway = gateway,
            client = client,
            serverName = profile.name.ifBlank { profile.baseUrl },
            onSelectMachine = { selected ->
                if (selected == machineId) stopNavigationRestore()
                else {
                    val owner = navigationOwner
                    val hint = navigation.latest(owner, selected)
                    if (owner != null && hint != null) restoreMachine(hint, owner)
                    else {
                        stopNavigationRestore()
                        navigationNotice = null
                        machineId = selected
                    }
                }
            },
            onOpenSettings = { stopNavigationRestore(); screen = Screen.Settings },
            onOpenWorkspace = { project, workspace ->
                if (machineId == client.defaultMachineId && workspace.canOpenScopedWorkspace(project)) {
                    stopNavigationRestore()
                    screen = Screen.Sessions(project, workspace)
                }
            },
            onOpenManage = { stopNavigationRestore(); screen = Screen.Manage },
            gatewayBase = profile.baseUrl.takeIf { currentCredentialOk },
            onBeginIncomingSession = ::stopNavigationRestore,
            navigationRestoreNotice = navigationNotice,
            onCancelNavigationRestore = if (navigationJob != null) ::stopNavigationRestore else null,
            onIncomingSession = { machine, verified ->
                if (screen == Screen.Projects && currentCredentialOk) {
                    machineId = machine
                    screen = Screen.Chat(verified.session, verified.project, verified.workspace)
                }
            },
            onAgent = { project, workspace, id ->
                if (machineId == client.defaultMachineId && workspace.canOpenScopedWorkspace(project)) {
                    stopNavigationRestore()
                    screen = Screen.Chat(SessionInfo(id, workspace.path, null, "", "", 0, "", false), project, workspace, catalogSession = false)
                }
            },
        )
        Screen.Manage -> ManageScreen(client = gateway, projectClient = client, onBack = { screen = Screen.Projects })
        is Screen.Files -> SourceHighlightScope(client) {
            FilesScreen(
                client = client, project = current.project, workspace = current.workspace,
                initialLocation = current.initialLocation,
                onLocationChanged = { location ->
                    val owner = screen as? Screen.Files
                    if (owner != null && owner.project.id == current.project.id && owner.workspace.id == current.workspace.id &&
                        currentGateway === gateway && selectedProfile?.readingIncarnation == navigationOwner &&
                        machineId == client.defaultMachineId && owner.latestLocation != location) {
                        screen = owner.copy(latestLocation = location)
                        recordNavigation(navigationOwner, MachineNavigationSelection(
                            machineId, owner.project.id, owner.workspace.id, NavigationLanding.Files, files = location,
                        ))
                    }
                },
                onBack = { screen = Screen.Sessions(current.project, current.workspace) },
            )
        }
        is Screen.Git -> org.viosonlee.piweb.ui.WorkspaceGitScreen(
            client = client, project = current.project, workspace = current.workspace,
            initialDiff = current.initialDiff,
            onDiffChanged = { diff ->
                val owner = screen as? Screen.Git
                if (owner != null && owner.project.id == current.project.id && owner.workspace.id == current.workspace.id &&
                    currentGateway === gateway && selectedProfile?.readingIncarnation == navigationOwner &&
                    machineId == client.defaultMachineId && owner.latestDiff != diff) {
                    screen = owner.copy(latestDiff = diff)
                    recordNavigation(navigationOwner, MachineNavigationSelection(
                        machineId, owner.project.id, owner.workspace.id, NavigationLanding.Git, git = diff,
                    ))
                }
            },
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
        )
        is Screen.Terminal -> TerminalScreen(
            client = client, projectId = current.project.id,
            workspaceId = current.workspace.id, workspacePath = current.workspace.path,
            initialTerminalId = current.initialTerminal,
            initialTerminalMissingLabel = "上次的终端已不可用，请重新选择",
            onTerminalSelected = { terminal ->
                val owner = screen as? Screen.Terminal
                if (owner != null && owner.project.id == current.project.id && owner.workspace.id == current.workspace.id &&
                    currentGateway === gateway && selectedProfile?.readingIncarnation == navigationOwner &&
                    machineId == client.defaultMachineId) {
                    screen = owner.copy(lastTerminal = terminal)
                    // Saved-state capture is not guaranteed to wait for the next recomposition.
                    recordNavigation(navigationOwner, MachineNavigationSelection(
                        machineId, owner.project.id, owner.workspace.id, NavigationLanding.Terminal, terminal = terminal,
                    ))
                }
            },
            onBack = { screen = Screen.Sessions(current.project, current.workspace) },
        )
        is Screen.Sessions -> SessionsScreen(
            client = client,
            project = current.project,
            workspace = current.workspace,
            onBack = { screen = Screen.Projects },
            onOpenSession = { screen = Screen.Chat(it, current.project, current.workspace) },
            onUpdates = { updates = UpdateMode.Manual },
            onOpenFiles = { screen = Screen.Files(current.project, current.workspace) },
            onOpenTerminal = { screen = Screen.Terminal(current.project, current.workspace) },
            onOpenGit = { screen = Screen.Git(current.project, current.workspace) },
            onOpenScheduledConversation = { hit ->
                if (machineId == client.defaultMachineId && screen == current) {
                    screen = Screen.Chat(hit.session, hit.project, hit.workspace)
                }
            },
        )
        is Screen.Chat -> key(client, current.project.id, current.workspace.id, current.session.cwd, current.session.id) {
            val bookmarkScope = selectedProfile?.readingIncarnation
                ?.takeIf { currentCredentialOk && current.catalogSession && client.defaultMachineId == machineId &&
                    current.project.id == current.workspace.projectId }
                ?.let { BookmarkScope(it, machineId, current.project.id, current.workspace.id,
                    current.session.id, current.session.cwd) }
                ?.takeIf { bookmarkStorageKey(it) != null }
            val watch = remember(current.session.id, client) {
                CompletionWatch(context, CompletionTarget(profile.baseUrl, machineId, current.project.id,
                    current.workspace.id, current.session.cwd, current.session.id))
            }
            SourceHighlightScope(client) {
                ChatScreen(
                    workspace = current.workspace,
                    watch = watch,
                    client = client,
                    session = current.session,
                    initialDraft = current.initialDraft,
                    bookmarkScope = bookmarkScope,
                    onBack = { screen = Screen.Sessions(current.project, current.workspace) },
                    onSwitchSession = { s2, d -> screen = Screen.Chat(s2, current.project, current.workspace, d ?: "") },
                )
            }
        }
    }
}

private const val READING_INCARNATION = "readingIncarnation"
private val serverProfileDiskLock = Any()
private val readingIncarnationGuard = ConnectionIncarnationCommitGuard()

internal data class SavedServerProfile(
    val name: String,
    val baseUrl: String,
    val credential: ServerCredential,
    val readingIncarnation: java.util.UUID? = null,
) {
    val profile: ServerProfile get() = ServerProfile(name, baseUrl, credential.cookie)
}

internal data class LoadedProfiles(
    val current: SavedServerProfile?,
    val savedProfiles: List<SavedServerProfile>,
    val error: String?,
)

/** 旧平文を移行し、復号できない資格情報は元の暗号文を保持する。 */
internal fun loadAndMigrateProfiles(
    prefs: android.content.SharedPreferences, allocateReadingIds: Boolean = false,
): LoadedProfiles = synchronized(serverProfileDiskLock) {
    val secure = org.viosonlee.piweb.api.SecureStore
    val values = prefs.all
    val currentUrl = normalizeBaseUrl((values["baseUrl"] as? String).orEmpty(), "")
    val currentRaw = (values["cookie"] as? String).orEmpty()
    val current = currentUrl.takeIf(::isValidBaseUrl)?.let {
        SavedServerProfile((values["name"] as? String).orEmpty(), it, ServerCredential.load(currentRaw, secure::decrypt))
    }
    val saved = mutableListOf<SavedServerProfile>()
    val bindings = mutableListOf<IncarnationBinding>()
    val raw = values["profiles"] as? String
    var profileArray: org.json.JSONArray? = null
    var bookmarkAuthorityKnown = !values.containsKey("profiles") || raw != null
    if (values.containsKey(READING_INCARNATION) && current == null) bookmarkAuthorityKnown = false
    if (current != null && (values["baseUrl"] !is String || values["cookie"] !is String ||
            (values.containsKey("name") && values["name"] !is String))) bookmarkAuthorityKnown = false
    val editor = prefs.edit()
    var migrationNeeded = false
    var error = if (current != null && !current.credential.canConnect) "当前服务器的登录凭证不可用，请重新认证" else null

    fun migrate(credential: ServerCredential, original: String): String =
        try {
            credential.storedValue(secure::encrypt)
        } catch (_: Exception) {
            if (error == null) error = "无法迁移部分已保存的服务器设置"
            original
        }

    if (current != null) {
        val stored = migrate(current.credential, currentRaw)
        if (stored != currentRaw) {
            editor.putString("cookie", stored)
            migrationNeeded = true
        }
    }
    if (raw != null) {
        val array = runCatching { org.json.JSONArray(raw) }.getOrNull()
        if (array == null) {
            bookmarkAuthorityKnown = false
            if (error == null) error = "无法读取已保存的服务器列表"
        } else {
            profileArray = array
            var changed = false
            for (i in 0 until array.length()) {
                val json = array.optJSONObject(i)
                if (json == null) {
                    bookmarkAuthorityKnown = false
                    continue
                }
                if (json.opt("baseUrl") !is String || json.opt("cookie") !is String ||
                    (json.has("name") && json.opt("name") !is String)) bookmarkAuthorityKnown = false
                val url = normalizeBaseUrl(json.optString("baseUrl"), "")
                val original = json.optString("cookie")
                val credential = ServerCredential.load(original, secure::decrypt)
                if (isValidBaseUrl(url)) {
                    saved += SavedServerProfile(json.optString("name"), url, credential)
                    bindings += IncarnationBinding(url, credential.canConnect,
                        readingIncarnationGuard.marker(json.has(READING_INCARNATION), json.opt(READING_INCARNATION)))
                } else bookmarkAuthorityKnown = false
                val migrated = migrate(credential, original)
                if (original != migrated) {
                    json.put("cookie", migrated)
                    changed = true
                }
            }
            if (changed) {
                editor.putString("profiles", array.toString())
                migrationNeeded = true
            }
        }
    }
    val minted = mutableSetOf<java.util.UUID>()
    val currentMarker = readingIncarnationGuard.marker(values.containsKey(READING_INCARNATION), values[READING_INCARNATION])
    // Resolve typed bookmark identity before the legacy deduplication for display.
    val proposed = if (bookmarkAuthorityKnown) {
        val match = current?.let { active -> saved.filter { it.baseUrl == active.baseUrl }.singleOrNull() }
        val exactAlias = current != null && match != null && current.credential.canConnect &&
            match.credential.canConnect && current.name == match.name && current.credential.cookie == match.credential.cookie
        planIncarnationMigration(bindings, current?.let { active ->
            IncarnationBinding(active.baseUrl, active.credential.canConnect, currentMarker)
        }, exactAlias) {
            if (allocateReadingIds) java.util.UUID.randomUUID() else java.util.UUID(0, 0)
        }
    } else null
    if (proposed != null && allocateReadingIds) {
        if (proposed.current != null && currentMarker == null) {
            minted += proposed.current
            editor.putString(READING_INCARNATION, proposed.current.toString())
        }
        var rowChanged = false
        for ((index, id) in proposed.rows.withIndex()) {
            if (id == null || bindings[index].existing != null) continue
            val row = checkNotNull(profileArray).getJSONObject(index)
            row.put(READING_INCARNATION, id.toString())
            minted += id
            rowChanged = true
        }
        if (rowChanged) editor.putString("profiles", checkNotNull(profileArray).toString())
    }
    val bound = when {
        minted.isNotEmpty() && !readingIncarnationGuard.commit(minted) { editor.commit() } ->
            proposed?.let { IncarnationMigration(it.rows.map { id -> id?.takeUnless { candidate -> candidate in minted } }, it.current?.takeUnless { candidate -> candidate in minted }) }
        minted.isEmpty() && migrationNeeded -> proposed.also { editor.apply() }
        else -> proposed
    }
    val active = current?.copy(readingIncarnation = bound?.current)
    val rows = saved.mapIndexedNotNull { index, row ->
        row.takeUnless { it.baseUrl == active?.baseUrl }?.copy(readingIncarnation = bound?.rows?.get(index))
    } + listOfNotNull(active)
    LoadedProfiles(active, rows, error)
}

/** 保存済み一覧と選択中の設定を、一つのトランザクションで更新する。 */
private fun persistServerProfiles(
    prefs: android.content.SharedPreferences,
    profiles: List<SavedServerProfile>,
    selected: SavedServerProfile?,
    minted: Set<java.util.UUID>,
): Boolean = synchronized(serverProfileDiskLock) {
    val secure = org.viosonlee.piweb.api.SecureStore
    val stored = prepareServerRows(profiles, selected) { it.credential.storedValue(secure::encrypt) }
    val array = org.json.JSONArray()
    for ((index, entry) in profiles.withIndex()) {
        array.put(org.json.JSONObject()
            .put("name", entry.name)
            .put("baseUrl", entry.baseUrl)
            .put("cookie", stored.credentials[index])
            .put(READING_INCARNATION, entry.readingIncarnation?.toString() ?: UNBOUND_INCARNATION_MARKER))
    }
    val editor = prefs.edit().putString("profiles", array.toString())
    if (selected == null) {
        editor.remove("name").remove("baseUrl").remove("cookie").remove(READING_INCARNATION)
    } else {
        editor.putString("name", selected.name)
            .putString("baseUrl", selected.baseUrl)
            .putString("cookie", checkNotNull(stored.selectedCredential))
            .putString(READING_INCARNATION, selected.readingIncarnation?.toString() ?: UNBOUND_INCARNATION_MARKER)
    }
    readingIncarnationGuard.commit(minted) { editor.commit() }
}

@Composable
private fun SettingsScreen(
    initial: ServerProfile,
    onUpdates: () -> Unit,
    savedProfiles: List<SavedServerProfile>,
    authError: String?,
    busy: Boolean,
    onSwitch: (SavedServerProfile) -> Unit,
    onDelete: (SavedServerProfile) -> Unit,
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
        SingleTitle("PI WEB 服务器设置", style = MaterialTheme.typography.headlineSmall)
        TextButton(onClick = onUpdates) { Text("应用更新") }
        CompletionSetting()
        HorizontalDivider()
        authError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        }
        if (savedProfiles.isNotEmpty()) {
            Text("已保存的服务器", fontWeight = FontWeight.Bold)
            for (saved in savedProfiles) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        SingleTitle(saved.name.ifBlank { saved.baseUrl })
                        SingleTitle(saved.baseUrl, style = MaterialTheme.typography.bodySmall, scroll = false)
                    }
                    if (saved.credential.canConnect) {
                        TextButton(enabled = !busy, onClick = { onSwitch(saved) }) { Text("连接") }
                    } else {
                        TextButton(enabled = !busy, onClick = {
                            name = saved.name
                            baseUrl = saved.baseUrl
                            cookie = ""
                        }) { Text("重新认证") }
                    }
                    TextButton(enabled = !busy, onClick = { onDelete(saved) }) { Text("删除") }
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
            enabled = !busy && isValidBaseUrl(normalizeBaseUrl(baseUrl, cookie)) && (normalizeCookie(cookie).isNotBlank() || normalizeCookie(baseUrl).isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存并连接") }
    }
}

private data class ProjectWorkspaces(
    val project: Project,
    val workspaces: List<Workspace>,
    val error: String? = null,
)

/** Tokens belong to a single visit, even if the same gateway client is reused. */
private class RemovalRecoveryLifetime {
    private var disposed = false
    private val tokens = mutableMapOf<String, Any>()

    fun begin(projectId: String): Any? {
        if (disposed) return null
        return Any().also { tokens[projectId] = it }
    }

    fun isCurrent(projectId: String, token: Any): Boolean = !disposed && tokens[projectId] === token
    fun invalidateRequests() = tokens.clear()
    fun dispose() {
        disposed = true
        invalidateRequests()
    }
}

@Composable
internal fun ProjectsScreen(
    gateway: PiWebClient,
    client: PiWebClient,
    serverName: String,
    onSelectMachine: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWorkspace: (Project, Workspace) -> Unit,
    onOpenManage: () -> Unit,
    onAgent: (Project, Workspace, String) -> Unit = { _, _, _ -> },
    gatewayBase: String? = null,
    onIncomingSession: ((String, ResolvedScheduledConversation) -> Unit)? = null,
    onBeginIncomingSession: () -> Unit = {},
    navigationRestoreNotice: String? = null,
    onCancelNavigationRestore: (() -> Unit)? = null,
) {
    var openLink by remember(gateway, gatewayBase) { mutableStateOf(false) }
    var reloadKey by remember(gateway) { mutableStateOf(0) }
    var machines by remember(gateway) { mutableStateOf<List<MachineInfo>>(emptyList()) }
    var machineError by remember(gateway) { mutableStateOf(false) }
    var menuOpen by remember(gateway) { mutableStateOf(false) }
    var selectedSettingsProject by remember(client) { mutableStateOf<Project?>(null) }
    var selectedWorktreeProject by remember(client) { mutableStateOf<Project?>(null) }
    var removalOffer by remember(client) { mutableStateOf<org.viosonlee.piweb.api.WorkspaceRemovalOffer?>(null) }
    var removalNotice by remember(client) { mutableStateOf<String?>(null) }
    var trust by remember(client) { mutableStateOf<Workspace?>(null) }
    val runs = remember(client) { androidx.compose.runtime.mutableStateMapOf<Pair<String, String>, WorkspaceRemovalRun>() }
    var output by remember(client) { mutableStateOf<WorkspaceRemovalRun?>(null) }
    val scope = rememberCoroutineScope()
    val projectListState = rememberLazyListState()
    var projectListBounds by remember { mutableStateOf(0f to 0f) }
    val context = LocalContext.current
    val orderPrefs = remember(context) { context.getSharedPreferences("project-order", Context.MODE_PRIVATE) }
    val orderKey = client.projectOrderScope
    var savedProjectOrder by remember(orderPrefs, orderKey) {
        mutableStateOf(parseProjectOrder(orderPrefs.getString(orderKey, null)))
    }
    val projectCenters = remember(client) { mutableStateMapOf<String, Float>() }
    var draggingProjectId by remember(client) { mutableStateOf<String?>(null) }
    var dragCenter by remember(client) { mutableStateOf(0f) }
    var dragPointer by remember(client) { mutableStateOf(0f) }
    var dragDirection by remember(client) { mutableStateOf(0f) }
    var orderBeforeDrag by remember(client) { mutableStateOf<List<String>>(emptyList()) }
    // Updated synchronously by pointer events; persistence must not wait for recomposition.
    var dragProjectOrder by remember(client) { mutableStateOf<List<String>?>(null) }
    fun saveProjectOrder(ids: List<String>) {
        val normalized = orderedProjectIds(ids, ids)
        savedProjectOrder = normalized
        orderPrefs.edit().putString(orderKey, encodeProjectOrder(normalized)).apply()
    }
    fun record(run: WorkspaceRemovalRun) {
        runs[run.projectId to run.targetId] = run
        if (run.status == WorkspaceRemovalStatus.SUCCEEDED) reloadKey++
    }
    val recovery = remember(client) { RemovalRecoveryLifetime() }
    DisposableEffect(recovery) { onDispose { recovery.dispose() } }
    fun selectProjectsMachine(machineId: String) {
        if (client.defaultMachineId != machineId) recovery.invalidateRequests()
        onSelectMachine(machineId)
    }
    suspend fun recover(project: Project, manual: Boolean) {
        val token = recovery.begin(project.id) ?: return
        fun isCurrent() = recovery.isCurrent(project.id, token)
        val before = runs.toMap()
        try {
            val scopes = client.workspaces(project.id)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!isCurrent()) return
            val history = client.removalHistory(project.id, scopes, ::isCurrent)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!isCurrent()) return
            history.forEach { run ->
                val k = run.projectId to run.targetId
                if (runs[k] == before[k] && (manual || run.status != WorkspaceRemovalStatus.SUCCEEDED) &&
                    (runs[k]?.pending != true || runs[k]?.let {
                        it.id == run.id && it.executionWorkspaceId == run.executionWorkspaceId &&
                            it.terminalId == run.terminalId && it.targetPath == run.targetPath &&
                            it.executionWorkspacePath == null
                    } == true)) runs[k] = run
            }
            if (manual) removalNotice = if (history.isEmpty()) "没有移除记录" else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (manual && isCurrent()) removalNotice = e.message
        }
    }
    output?.let { run ->
        TerminalScreen(client, run.projectId, run.executionWorkspaceId, "移除输出 · ${run.targetPath}",
            initialTerminalId = run.terminalId,
            verifyCurrentScope = { client.hasCurrentRemovalExecution(run) },
            onBack = { output = null })
        return
    }
    val selectedId by rememberUpdatedState(client.defaultMachineId)
    var loading by remember(client, reloadKey) { mutableStateOf(true) }
    var error by remember(client, reloadKey) { mutableStateOf<String?>(null) }
    var groups by remember(client, reloadKey) { mutableStateOf<List<ProjectWorkspaces>>(emptyList()) }
    val orderedGroups = remember(groups, savedProjectOrder) {
        val order = orderedProjectIds(groups.map { it.project.id }, savedProjectOrder)
        groups.sortedBy { order.indexOf(it.project.id) }
    }
    val latestProjectOrder = rememberUpdatedState(orderedGroups.map { it.project.id })
    val latestSaveProjectOrder = rememberUpdatedState<(List<String>) -> Unit> { saveProjectOrder(it) }
    val reorderHysteresis = with(LocalDensity.current) { 8.dp.toPx() }
    val projectSpacing = with(LocalDensity.current) { 12.dp.toPx() }
    fun reorderAt(center: Float, direction: Float) {
        val id = draggingProjectId ?: return
        val current = dragProjectOrder ?: return
        val cards = projectListState.layoutInfo.visibleItemsInfo.mapNotNull { item ->
            val key = item.key as? String ?: return@mapNotNull null
            ProjectDragCard(key, projectListBounds.first + item.offset + item.size / 2f, item.size.toFloat())
        }
        // Reconstruct the pending order instead of dropping pointer updates before the next layout.
        val next = reorderDraggedProject(current, id, center, direction,
            projectDragCenters(current, cards, projectSpacing), reorderHysteresis)
        if (next != current) {
            // Keep the viewport at its index/offset, not anchored to a key that just moved.
            // Otherwise dragging the first visible card can advance again after every layout.
            projectListState.requestScrollToItem(projectListState.firstVisibleItemIndex,
                projectListState.firstVisibleItemScrollOffset)
            dragProjectOrder = next
            savedProjectOrder = next
        }
    }
    val latestReorderAt = rememberUpdatedState<(Float, Float) -> Unit> { center, direction -> reorderAt(center, direction) }
    val edgeSize = with(LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(draggingProjectId, dragCenter, projectCenters.toMap()) {
        if (draggingProjectId != null) latestReorderAt.value(dragCenter, dragDirection)
    }
    LaunchedEffect(client, draggingProjectId) {
        if (draggingProjectId == null) return@LaunchedEffect
        while (true) {
            val direction = when {
                dragPointer < projectListBounds.first + edgeSize -> -1f
                dragPointer > projectListBounds.second - edgeSize -> 1f
                else -> 0f
            }
            if (direction != 0f) {
                projectListState.scrollBy(direction * edgeSize / 4)
                dragDirection = direction
                latestReorderAt.value(dragCenter, direction)
            }
            delay(16)
        }
    }

    LaunchedEffect(gateway, reloadKey) {
        machineError = false
        try {
            val result = gateway.machines().filter { it.id.isNotBlank() }.distinctBy { it.id }
            ensureActive()
            machines = result
            if (selectedId != LOCAL_MACHINE_ID && result.none { it.id == selectedId }) {
                selectProjectsMachine(LOCAL_MACHINE_ID)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            machineError = true
        }
    }
    LaunchedEffect(client, reloadKey) {
        val loaded = mutableListOf<ProjectWorkspaces>()
        try {
            for (project in client.projects()) {
                val workspaces = try {
                    client.workspaces(project.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    loaded += ProjectWorkspaces(project, emptyList(), e.message ?: "读取失败")
                    continue
                }
                loaded += ProjectWorkspaces(project, workspaces)
            }
            ensureActive()
            groups = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "连接错误：${e.message}"
        }
        loading = false
    }

    if (openLink && gatewayBase != null && onIncomingSession != null) {
        IncomingSessionLinkDialog(gateway, gatewayBase, machines.filter { it.kind == "remote" }.map { it.id },
            onOpen = { machine, result -> openLink = false; onIncomingSession(machine, result) },
            onClose = { openLink = false },
        )
    }
    val currentMachine = machines.firstOrNull { it.id == client.defaultMachineId }
    val machineLabel = currentMachine?.name?.ifBlank { null }
        ?: if (client.defaultMachineId == LOCAL_MACHINE_ID) "本机" else client.defaultMachineId
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        MobileHeader("项目", serverName) {
            if (gatewayBase != null && onIncomingSession != null) {
                MoreActions("项目操作") { close ->
                    DropdownMenuItem(text = { Text("打开会话链接") }, onClick = { close(); onBeginIncomingSession(); openLink = true })
                }
            }
            ReloadButton { reloadKey++ }
            IconButton(onClick = onOpenManage) { Icon(Icons.Rounded.Build, "管理") }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Rounded.Settings, "设置") }
        }
        Box {
            androidx.compose.material3.FilledTonalButton(onClick = { menuOpen = true }) {
                SingleTitle("机器 · $machineLabel", Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.KeyboardArrowDown, "切换机器")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val localName = machines.firstOrNull { it.id == LOCAL_MACHINE_ID }?.name?.ifBlank { null }
                DropdownMenuItem(
                    text = { SingleTitle(localName ?: "本机") },
                    onClick = { menuOpen = false; selectProjectsMachine(LOCAL_MACHINE_ID) },
                )
                machines.filter { it.id != LOCAL_MACHINE_ID }.forEach { machine ->
                    DropdownMenuItem(
                        text = { SingleTitle(machine.name.ifBlank { machine.id }) },
                        onClick = { menuOpen = false; selectProjectsMachine(machine.id) },
                    )
                }
            }
        }
        if (onCancelNavigationRestore != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("正在恢复上次工作区…", Modifier.weight(1f))
                TextButton(onClick = onCancelNavigationRestore) { Text("留在项目页") }
            }
        }
        navigationRestoreNotice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (machineError) {
            Text("无法读取机器列表，可点「刷新」重试。", color = MaterialTheme.colorScheme.error)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        removalNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            groups.isEmpty() && error == null -> Text("这台机器没有项目。")
            groups.isNotEmpty() -> LazyColumn(
                state = projectListState,
                modifier = Modifier.onGloballyPositioned {
                    val top = it.positionInRoot().y
                    projectListBounds = top to top + it.size.height
                },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(orderedGroups, key = { it.project.id }) { group ->
                    val projectId = group.project.id
                    var handleTop by remember(projectId) { mutableStateOf(0f) }
                    Box(
                        Modifier.fillMaxWidth().zIndex(if (draggingProjectId == projectId) 1f else 0f).onGloballyPositioned {
                            projectCenters[projectId] = it.positionInRoot().y + it.size.height / 2f
                        },
                    ) {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().graphicsLayer {
                                if (draggingProjectId == projectId) translationY = dragCenter - (projectCenters[projectId] ?: dragCenter)
                            },
                        ) {
                        Column(Modifier.padding(vertical = 10.dp)) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SingleTitle(group.project.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                    Icon(
                                        Icons.Rounded.MoreVert,
                                        contentDescription = "长按拖动排序：${group.project.name}",
                                        modifier = Modifier.size(48.dp)
                                            .semantics {
                                                customActions = listOf(
                                                    CustomAccessibilityAction("上移项目") {
                                                        val ids = latestProjectOrder.value
                                                        val index = ids.indexOf(projectId)
                                                        if (index <= 0) false else {
                                                            latestSaveProjectOrder.value(moveProjectId(ids, projectId, index - 1))
                                                            true
                                                        }
                                                    },
                                                    CustomAccessibilityAction("下移项目") {
                                                        val ids = latestProjectOrder.value
                                                        val index = ids.indexOf(projectId)
                                                        if (index < 0 || index >= ids.lastIndex) false else {
                                                            latestSaveProjectOrder.value(moveProjectId(ids, projectId, index + 1))
                                                            true
                                                        }
                                                    },
                                                )
                                            }
                                            .onGloballyPositioned { handleTop = it.positionInRoot().y }
                                            .pointerInput(client, projectId) {
                                                var pointerY = 0f
                                                var grabOffset = 0f
                                                detectDragGesturesAfterLongPress(
                                                    onDragStart = { start ->
                                                        orderBeforeDrag = savedProjectOrder
                                                        dragProjectOrder = latestProjectOrder.value
                                                        dragDirection = 0f
                                                        draggingProjectId = projectId
                                                        pointerY = handleTop + start.y
                                                        dragPointer = pointerY
                                                        dragCenter = projectCenters[projectId] ?: pointerY
                                                        grabOffset = pointerY - dragCenter
                                                    },
                                                    onDrag = { change, amount ->
                                                        change.consume()
                                                        pointerY += amount.y
                                                        dragPointer = pointerY
                                                        dragCenter = pointerY - grabOffset
                                                        if (amount.y != 0f) dragDirection = amount.y
                                                        latestReorderAt.value(dragCenter, dragDirection)
                                                    },
                                                    onDragEnd = {
                                                        dragProjectOrder?.let { latestSaveProjectOrder.value(it) }
                                                        dragProjectOrder = null
                                                        draggingProjectId = null
                                                    },
                                                    onDragCancel = {
                                                        savedProjectOrder = orderBeforeDrag
                                                        dragProjectOrder = null
                                                        draggingProjectId = null
                                                    },
                                                )
                                            },
                                    )
                                }
                                SingleTitle(group.project.path, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, scroll = false)
                                Row {
                                    TextButton(onClick = { selectedSettingsProject = group.project }) { Text("项目设置") }
                                    TextButton(onClick = { scope.launch { recover(group.project, true) } }) { Text("移除记录") }
                                }
                                LaunchedEffect(client, group, reloadKey) {
                                    if (group.workspaces.any { !it.isMain && it.canOpenScopedWorkspace(group.project) }) recover(group.project, false)
                                }
                                runs.values.filter { it.projectId == group.project.id }.forEach { run ->
                                    WorkspaceRemovalStatusCard(client, run,
                                        onUpdate = { if (runs[run.projectId to run.targetId] == run) record(it) },
                                        onOutput = { output = run },
                                        onDismiss = { runs.remove(run.projectId to run.targetId) })
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("工作区", style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.weight(1f))
                                    TextButton(onClick = { selectedWorktreeProject = group.project }) {
                                        Text("新建 Git 工作树")
                                    }
                                }
                                group.error?.let {
                                    Text("无法读取工作区：$it", color = MaterialTheme.colorScheme.error)
                                }
                                if (group.error == null && group.workspaces.isEmpty()) {
                                    Text("此项目暂无工作区。", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            group.workspaces.forEach { workspace ->
                                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                if (!workspace.canOpenScopedWorkspace(group.project)) {
                                    Text("此工作区的身份或路径未核实，无法打开。",
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        style = MaterialTheme.typography.bodySmall)
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(
                                            Modifier.weight(1f)
                                                .clickable { onOpenWorkspace(group.project, workspace) }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                        ) {
                                            val name = workspace.label.ifBlank {
                                                if (workspace.isMain) "主工作区" else workspace.path.substringAfterLast('/')
                                            }
                                            SingleTitle(if (workspace.isMain && name != "主工作区") "$name · 主工作区" else name)
                                            SingleTitle(workspace.path, style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant, scroll = false)
                                        }
                                        TextButton(
                                            onClick = { trust = workspace },
                                            modifier = Modifier.semantics {
                                                contentDescription = "管理工作区信任：${workspace.path}"
                                            },
                                        ) { Text("信任") }
                                        workspace.removal?.takeUnless { runs[group.project.id to workspace.id]?.pending == true }?.let { offer ->
                                            TextButton(onClick = { removalOffer = offer }) { Text("移除") }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
    trust?.let { workspace -> key(client, workspace) { TrustDialog(client, workspace) { trust = null } } }
    selectedSettingsProject?.let { project ->
        androidx.compose.runtime.key(client, project.id) {
            org.viosonlee.piweb.ui.ProjectSettingsDialog(
                client, project, onSaved = { reloadKey++ }, onDismiss = { selectedSettingsProject = null },
            )
        }
    }
    selectedWorktreeProject?.let { project ->
        androidx.compose.runtime.key(client, project.id) {
            org.viosonlee.piweb.ui.WorkspaceWorktreeDialog(
                client, project, onRefresh = { reloadKey++ }, onDismiss = { selectedWorktreeProject = null },
                onOpen = { workspace, session ->
                    selectedWorktreeProject = null
                    if (session == null) onOpenWorkspace(project, workspace) else onAgent(project, workspace, session)
                },
            )
        }
    }
    removalOffer?.let { offer ->
        org.viosonlee.piweb.ui.WorkspaceRemovalDialog(
            client, offer, onDismiss = { removalOffer = null },
            onRun = { run ->
                removalOffer = null
                removalNotice = null
                val execution = groups.singleOrNull { it.project.id == run.projectId }?.workspaces
                    ?.verifiedRemovalExecution(run.projectId, run.executionWorkspaceId)
                record(run.copy(executionWorkspacePath = execution?.path))
            },
            onNeedsRefresh = { message ->
                removalOffer = null
                removalNotice = message
                reloadKey++
            },
        )
    }
}

private enum class TranscriptJump { Top, End }

@Composable
internal fun ChatScreen(
    client: PiWebClient,
    session: SessionInfo,
    onBack: () -> Unit,
    watch: CompletionWatch? = null,
    workspace: Workspace? = null,
    initialDraft: String = "",
    bookmarkScope: BookmarkScope? = null,
    onSwitchSession: (SessionInfo, String?) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val tray = remember(client, session.id, session.archived) { NoticeTrayState(client, session, scope) }
    var title by remember(session.id, session.title) { mutableStateOf(session.title) }
    var status by remember { mutableStateOf(SessionStatus(false, false, null, null)) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf(initialDraft) }
    var sending by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var models by remember { mutableStateOf<List<ModelInfo>>(emptyList()) }
    var showModels by remember { mutableStateOf(false) }
    var thinkingLevels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showThinking by remember { mutableStateOf(false) }
    var commands by remember { mutableStateOf<List<SlashCommandInfo>>(emptyList()) }
    val dialogRequests = remember(client, session.id) { mutableSetOf<String>() }
    var askRequest by remember { mutableStateOf<AskRequestInfo?>(null) }
    var commandSelect by remember { mutableStateOf<CommandResultInfo?>(null) }
    var treeSnapshot by remember(client, session.id) { mutableStateOf<SessionTreeSnapshot?>(null) }
    var treeBusy by remember(client, session.id) { mutableStateOf(false) }
    var treeError by remember(client, session.id) { mutableStateOf<String?>(null) }
    var branchEpoch by remember(client, session.id) { mutableStateOf(0) }
    var history by remember(client, session.id) {
        mutableStateOf<TranscriptHistoryPage?>(null, androidx.compose.runtime.referentialEqualityPolicy())
    }
    var historyReady by remember(client, session.id) { mutableStateOf(false) }
    var historyBusy by remember(client, session.id) { mutableStateOf(false) }
    var historyError by remember(client, session.id) { mutableStateOf<String?>(null) }
    var earlierJob by remember(client, session.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val historyRequests = remember(client, session.id) { UiRequestEpoch() }
    var tailScroll by remember(client, session.id) { mutableStateOf(0) }
    var jumpSerial by remember(client, session.cwd, session.id, session.archived, branchEpoch) { mutableStateOf(0) }
    var handledTailScroll by remember(client, session.cwd, session.id, session.archived, branchEpoch) {
        mutableStateOf(tailScroll)
    }
    var requestedEdge by remember(client, session.cwd, session.id, session.archived, branchEpoch) {
        mutableStateOf<TranscriptJump?>(null)
    }
    // Null retains the original geometric follow policy. Explicit jumps or actual
    // upward user input can pause it even while the viewport happens to fit everything.
    var followOverride by remember(client, session.cwd, session.id, session.archived, branchEpoch) {
        mutableStateOf<Boolean?>(null)
    }
    var viewportJob by remember(client, session.cwd, session.id, session.archived, branchEpoch) { mutableStateOf<Job?>(null) }

    val density = LocalDensity.current
    val thresholdPx = with(density) { 64.dp.roundToPx() }
    val horizontalPaddingPx = with(density) { 16.dp.roundToPx() } * 2
    val topHistory = remember(client, session.cwd, session.id, session.archived, workspace?.projectId, workspace?.id,
        branchEpoch, density, thresholdPx, horizontalPaddingPx) {
        TranscriptTopHistoryViewport(thresholdPx, horizontalPaddingPx)
    }
    val validBookmarkScope = remember(bookmarkScope, client, session.id, session.cwd, workspace?.projectId, workspace?.id) {
        bookmarkScope?.takeIf { requested ->
            requested.machine == client.defaultMachineId && requested.session == session.id &&
                requested.cwd == session.cwd &&
                (workspace == null || (requested.project == workspace.projectId && requested.workspace == workspace.id)) &&
                bookmarkStorageKey(requested) != null
        }
    }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val bookmarkDisk = remember(appContext, validBookmarkScope) { validBookmarkScope?.let { TranscriptBookmarkDisk(appContext) } }
    val bookmarkOwner = remember(client, validBookmarkScope) { TranscriptBookmarkRestore() }
    var restoreHold by remember(bookmarkOwner) { mutableStateOf(bookmarkDisk != null) }
    var bookmarkCanSave by remember(bookmarkOwner) { mutableStateOf(false) }
    var viewportSettled by remember(bookmarkOwner) { mutableStateOf(false) }
    var restoreJob by remember(bookmarkOwner) { mutableStateOf<Job?>(null) }
    var restoreEarlierJob by remember(bookmarkOwner) { mutableStateOf<Job?>(null) }
    var staleBookmarkLayout by remember(bookmarkOwner) { mutableStateOf<androidx.compose.foundation.lazy.LazyListLayoutInfo?>(null) }
    var bookmarkComposed by remember(bookmarkOwner) {
        mutableStateOf<TranscriptHistoryPage?>(null, androidx.compose.runtime.referentialEqualityPolicy())
    }
    val composedHistory = history
    val bookmarkProjection by remember(bookmarkOwner) {
        derivedStateOf {
            val verified = history
            if (restoreHold || validBookmarkScope == null || verified == null) null else ReadingAnchorProjection(verified, validBookmarkScope)
        }
    }
    SideEffect {
        topHistory.onHistoryComposed(composedHistory)
        if (bookmarkDisk != null) bookmarkComposed = composedHistory
    }
    DisposableEffect(topHistory) { onDispose { topHistory.reset() } }

    fun cancelViewportJob() {
        val outdated = viewportJob
        viewportJob = null
        outdated?.cancel()
    }

    fun acceptUserBookmarkPosition() {
        if (bookmarkDisk == null) return
        bookmarkOwner.userPositionApplied()
        bookmarkCanSave = true
        viewportSettled = true
    }

    fun replacingBookmarkLayout() {
        if (bookmarkDisk == null) return
        staleBookmarkLayout = listState.layoutInfo
    }

    fun restartPendingJumpAfterRowsChange(): Boolean {
        if (requestedEdge == null) return false
        // requestScrollToItem() would cancel a still-pending explicit jump.
        // Retire the old viewport job and reapply the same intent to fresh rows.
        cancelViewportJob()
        tailScroll++
        return true
    }

    fun historyHeaderCount() = if ((history?.start ?: 0) > 0) 1 else 0

    fun viewport(): TranscriptViewport? {
        val header = historyHeaderCount()
        val row = listState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.index in header until header + messages.size
        } ?: return null
        return TranscriptViewport(row.index - header, -row.offset)
    }

    fun topHistorySample(): TranscriptTopHistoryViewport.Sample? {
        val page = history?.takeIf { historyReady } ?: return null
        return topHistory.sample(page, listState.layoutInfo, messages.size + historyHeaderCount(),
            listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset,
            TranscriptHistoryHeaderShape(historyBusy, historyError))
    }

    fun placeTranscriptAnchor(index: Int, scrollOffset: Int) {
        topHistory.expectAnchorPlacement(listState.layoutInfo, messages.size + historyHeaderCount(), index)
        listState.requestScrollToItem(index, scrollOffset)
    }

    fun invalidateEarlierReads(clearError: Boolean = true) {
        historyRequests.advance()
        earlierJob?.cancel()
        earlierJob = null
        historyBusy = false
        if (clearError) historyError = null
    }

    fun stopBookmarkRestore(useTailFallback: Boolean = false) {
        if (!restoreHold) return
        bookmarkOwner.invalidate()
        restoreHold = false
        if (restoreEarlierJob != null && earlierJob === restoreEarlierJob) invalidateEarlierReads()
        restoreEarlierJob = null
        restoreJob?.cancel()
        if (useTailFallback && requestedEdge == null && messages.isNotEmpty()) tailScroll++
    }

    fun pauseArchivedPagination() {
        historyReady = false
        invalidateEarlierReads(clearError = false)
    }

    fun reloadArchived() {
        // Invalidate at the click, before Compose starts the new effect.
        stopBookmarkRestore(useTailFallback = true)
        pauseArchivedPagination()
        topHistory.reset()
        cancelViewportJob()
        branchEpoch++
    }

    fun startEarlier(expectedCursor: Int?, restored: CompletableDeferred<Int?>? = null): Job? {
        val before = history ?: return null
        if (before.start <= 0 || historyBusy || !historyReady ||
            (expectedCursor != null && expectedCursor != before.start)) return null
        val request = historyRequests.advance()
        historyBusy = true
        historyError = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var accepted: Int? = null
            try {
                val page = client.earlierTranscript(session, before.start)
                ensureActive()
                if (!historyRequests.current(request) || history !== before ||
                    (restored != null && !restoreHold)) return@launch
                if (restored != null && page.entries.size > 100) return@launch
                val merged = before.prependEarlier(page) ?: throw IllegalStateException("历史范围已变化，请重试")
                val view = if (restored == null && requestedEdge == null && followOverride != true) viewport() else null
                val added = page.messages
                if (added.isNotEmpty() || merged.start == 0) replacingBookmarkLayout()
                history = merged
                messages.addAll(0, added)
                accepted = merged.start
                if (restored == null && !restartPendingJumpAfterRowsChange()) {
                    // Preserve the existing first visible row and pixel offset during ordinary prepend.
                    view?.let { placeTranscriptAnchor(it.afterPrepend(added.size, historyHeaderCount()), it.scrollOffset) }
                    if (followOverride == true) tailScroll++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (restored == null && historyRequests.current(request)) {
                    historyError = e.message ?: "无法加载较早的消息"
                }
            } finally {
                if (historyRequests.current(request)) {
                    earlierJob = null
                    historyBusy = false
                }
                restored?.complete(accepted)
            }
        }
        earlierJob = job
        if (restored != null) restoreEarlierJob = job
        job.start()
        return job
    }

    fun loadEarlier(expectedCursor: Int? = null) {
        startEarlier(expectedCursor)
    }

    fun jumpTo(edge: TranscriptJump) {
        if (messages.isEmpty()) return
        stopBookmarkRestore()
        cancelViewportJob()
        topHistory.explicitTop = if (edge == TranscriptJump.Top) topHistory.start(topHistorySample()) else null
        followOverride = edge == TranscriptJump.End
        requestedEdge = edge
        jumpSerial++
    }

    val userScroll = remember(topHistory, bookmarkOwner) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    stopBookmarkRestore()
                    topHistory.explicitTop = null
                    topHistory.userMotion = topHistory.start(topHistorySample())
                    if (available.y > 0f) {
                        followOverride = false
                        requestedEdge = null
                        cancelViewportJob()
                    } else if (followOverride == false) {
                        // Resume the existing geometric following policy when the user returns to latest.
                        followOverride = null
                    }
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val motion = topHistory.userMotion
                topHistory.userMotion = null
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                    acceptUserBookmarkPosition()
                    topHistory.claim(motion, topHistorySample(), TranscriptTopIntent.USER_SCROLL,
                        historyReady, historyBusy, consumed.y)?.let(::loadEarlier)
                }
                return Offset.Zero
            }
        }
    }

    fun refreshBranch() {
        stopBookmarkRestore()
        topHistory.reset()
        cancelViewportJob()
        invalidateEarlierReads()
        history = null
        historyReady = false
        messages.clear()
        askRequest = null
        status = status.copy(pendingDialogs = emptyList())
        branchEpoch++
    }

    fun applyCommandResult(result: CommandResultInfo) {
        result.message?.let { tray.command(it, if (result.type == "unsupported") "warning" else "info") }
        when (result.type) {
            "select" -> if (result.requestId != null) commandSelect = result
            "tree" -> { treeError = null; treeSnapshot = result.tree }
            else -> {
                val next = result.session
                if (next != null && next.id != session.id) onSwitchSession(next, result.promptDraft)
                else result.promptDraft?.let { draft = it }
            }
        }
    }
    var follow by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf(emptyList<PendingAttachment>()) }
    var saveImages by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(workspace?.attachmentsFolder.orEmpty()) }
    var readProgress by remember { mutableStateOf("") }
    val attachmentEpoch = remember { UiRequestEpoch() }
    var attachmentReading by remember { mutableStateOf(false) }
    var attachmentJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun cancelAttachmentRead() {
        attachmentEpoch.advance()
        attachmentJob?.cancel()
        attachmentJob = null
        attachmentReading = false
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickAttachment = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty() && !sending && !session.archived) {
            cancelAttachmentRead()
            val ticket = attachmentEpoch.advance()
            attachmentReading = true
            attachmentJob = scope.launch {
                try {
                    require(uris.size + attachments.size <= 16) { "单次最多 16 个附件" }
                    val selected = attachments.toMutableList()
                    for ((index, uri) in uris.withIndex()) {
                        readProgress = "读取附件 ${index + 1} / ${uris.size}"
                        val remaining = MAX_ATTACHMENT_BYTES - selected.sumOf { it.byteCount }
                        selected += withContext(Dispatchers.IO) {
                            readAttachment(context.contentResolver, uri, remaining)
                        }
                    }
                    if (attachmentEpoch.current(ticket)) attachments = selected
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (attachmentEpoch.current(ticket)) error = e.message
                } finally {
                    if (attachmentEpoch.current(ticket)) {
                        attachmentReading = false
                        attachmentJob = null
                    }
                }
            }
        }
    }

    LaunchedEffect(client, session.id, branchEpoch, session.archived) {
        if (session.archived) {
            val requestedBranch = branchEpoch
            pauseArchivedPagination()
            cancelAttachmentRead()
            status = SessionStatus(false, false, null, null)
            askRequest = null
            commandSelect = null
            treeSnapshot = null
            showModels = false
            showThinking = false
            try {
                val page = client.earlierTranscript(session)
                ensureActive()
                if (requestedBranch != branchEpoch) return@LaunchedEffect
                val followTail = followOverride ?: (messages.isEmpty() || !listState.canScrollForward)
                val anchor = if (followTail) null else viewport()
                val anchorMessage = anchor?.let { messages.getOrNull(it.messageIndex) }
                val merged = history.mergeFreshTail(page)
                topHistory.suspendPlacement()
                replacingBookmarkLayout()
                history = merged
                messages.clear()
                messages += merged.messages
                historyReady = true
                historyError = null
                error = null
                if (!restartPendingJumpAfterRowsChange()) {
                    val index = anchorMessage?.let { restoreTranscriptRow(it, messages) } ?: -1
                    if (index >= 0 && anchor != null) {
                        placeTranscriptAnchor(index + historyHeaderCount(), anchor.scrollOffset)
                    } else {
                        tailScroll++
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (requestedBranch == branchEpoch) {
                    // Keep the last known transcript and allow older pages again if it exists.
                    historyReady = history != null
                    stopBookmarkRestore(useTailFallback = true)
                    error = "无法读取已归档会话"
                }
            }
            return@LaunchedEffect
        }
        runCatching { models = client.chatModels(session) }
        runCatching { thinkingLevels = client.chatThinkingLevels(session) }
        runCatching { commands = client.chatCommands(session) }
    }
    // HTTP の応答は状態全体を上書きしない。ダイアログの一覧は snapshot / WS が管理する。
    fun submitDialog(id: String, action: suspend () -> Unit) {
        if (!dialogRequests.add(id)) return
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (status.pendingDialogs.any { it.dialogId == id }) error = e.message
            } finally {
                dialogRequests.remove(id)
            }
        }
    }

    fun applyEvent(event: JSONObject) {
        val wasAtEnd = followOverride ?: (!listState.canScrollForward && !listState.isScrollInProgress)
        val oldCount = messages.size
        val oldTail = messages.lastOrNull()
        when (event.optString("type")) {
            "notifications.inbox" -> tray.receive(event)
            "command.output" -> tray.command(event.optString("message"), event.optString("level"))
            "session.name" -> title = event.optString("name").ifBlank { session.firstMessage.ifBlank { session.id } }
            "message.append", "assistant.start" -> {
                event.optJSONObject("message")?.let { raw ->
                    val streamId = raw.optString("streamId").ifBlank { null }
                        ?: event.optString("streamId").ifBlank { null }
                    val parsed = PiWebClient.parseMessage(raw)
                    if (PiWebClient.isVisible(raw)) messages += parsed.copy(streamId = streamId)
                    val ask = raw.optJSONObject("details")?.optJSONObject("ask")
                        ?.let { parseAskRequest(it) }
                    if (ask != null) askRequest = ask
                    else if (parsed.role in setOf("user", "assistant", "toolResult") || raw.optString("customType") == "pi-web.ask.answers") askRequest = null
                }
            }
            // 最終メッセージでストリーミング途中の行を校正する（上流 applyFinalMessage 相当）。
            "message.end" -> event.optJSONObject("message")?.let { raw ->
                if (PiWebClient.isVisible(raw)) applyFinalMessage(messages, raw)
                val ask = raw.optJSONObject("details")?.optJSONObject("ask")
                    ?.let { parseAskRequest(it) }
                if (ask != null) askRequest = ask
                else if (raw.optString("customType") == "pi-web.ask.answers" ||
                    raw.optString("role") in setOf("user", "assistant", "toolResult")
                ) askRequest = null
            }
            "dialog.opened" -> event.optJSONObject("dialog")?.let {
                status = status.openDialog(parsePendingDialog(it))
            }
            "dialog.closed" -> status = status.closeDialog(event.optString("dialogId"))
            "shell.start", "shell.chunk", "shell.end" -> {
                status = status.copy(isBashRunning = event.optString("type") != "shell.end")
                messages.shellEvent(event)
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
                    privateRecord = org.viosonlee.piweb.api.privateRequest(event),
                )
                val index = if (toolCallId == null) -1 else
                    messages.indexOfLast { it.streamId == toolCallId }
                if (index >= 0) messages[index] = finished else messages += finished
                event.optJSONObject("details")?.let { details ->
                    details.optJSONObject("ask")?.let { parseAskRequest(it) }?.let { askRequest = it }
                }
            }
            "status.update" -> event.optJSONObject("status")?.let {
                val wasStreaming = status.isStreaming
                status = PiWebClient.parseStatus(it)
                if (status.isStreaming) watch?.start() else if (wasStreaming) watch?.ended()
            }
            "agent.start" -> {
                status = status.copy(isStreaming = true)
                watch?.start()
            }
            "agent.end" -> {
                status = status.copy(isStreaming = false)
                watch?.ended()
            }
            "session.error" -> error = event.optString("message")
            "session.tree.changed" -> {
                if (!treeBusy) treeSnapshot = null
                refreshBranch()
            }
            else -> Unit
        }
        if (wasAtEnd && messages.isNotEmpty() &&
            (messages.size != oldCount || messages.lastOrNull() !== oldTail)
        ) tailScroll++
    }

    DisposableEffect(client, session.id, branchEpoch, session.archived) {
        var socket: WebSocket? = null
        var disposed = false
        var generation = 0
        var attempt = 0
        val attachedBranch = branchEpoch
        fun attached() = !disposed && attachedBranch == branchEpoch
        // 状態機械: 接続確立 (onOpen) → スナップショット → バッファ対帳 → live。
        // ハンドシェイク完了前にスナップショットを取ると購読窓が開くため、順序を守る。
        // 世代番号で旧接続のコールバック・遅いスナップショットを無効化する。
        fun connect() {
            val gen = ++generation
            fun isCurrent() = attached() && gen == generation
            val replay = SessionReplay(MAX_BUFFERED_EVENTS) { if (isCurrent()) applyEvent(it) }

            // コールバックの到着順に Main で世代を確定し、切断後のイベントを破棄する。
            fun scheduleReconnect() {
                if (!isCurrent()) return
                val scheduledGeneration = ++generation
                if (historyReady) stopBookmarkRestore()
                historyReady = false
                invalidateEarlierReads()
                error = "连接断开，正在自动重连…"
                val backoff = minOf(1000L * (1L shl minOf(attempt, 4)), 15000L)
                attempt++
                scope.launch {
                    kotlinx.coroutines.delay(backoff)
                    if (attached() && scheduledGeneration == generation) connect()
                }
            }

            socket = client.sessionEvents(
                session,
                onEvent = { event ->
                    scope.launch {
                        if (!isCurrent()) return@launch
                        if (!replay.receive(event)) {
                            // バッファ上限超過: 取りこぼしを黙認せず再同期する。
                            socket?.close(1011, "buffer overflow")
                            scheduleReconnect()
                        }
                    }
                },
                onClosed = { scope.launch { scheduleReconnect() } },
                onOpen = {
                    scope.launch {
                        if (!isCurrent()) return@launch
                        tray.refresh()
                        var synced = false
                        var tries = 0
                        while (!synced && isCurrent()) {
                            try {
                                val snapshot = client.transcriptSnapshot(session)
                                if (!isCurrent()) return@launch
                                val followTail = followOverride ?: (messages.isEmpty() || !listState.canScrollForward)
                                val anchor = if (followTail) null else viewport()
                                val anchorMessage = anchor?.let { messages.getOrNull(it.messageIndex) }
                                val merged = history.mergeFreshTail(snapshot.page)
                                invalidateEarlierReads()
                                topHistory.suspendPlacement()
                                replacingBookmarkLayout()
                                history = merged
                                historyReady = true
                                messages.clear()
                                messages += merged.messages
                                snapshot.partial?.let { messages += it }
                                askRequest = snapshot.ask
                                status = snapshot.status
                                if (status.isStreaming) watch?.start() else watch?.ended()
                                error = null
                                replay.join(snapshot.seq)
                                if (!restartPendingJumpAfterRowsChange()) {
                                    if (followTail) {
                                        tailScroll++
                                    } else {
                                        val index = anchorMessage?.let { restoreTranscriptRow(it, messages) } ?: -1
                                        if (index >= 0 && anchor != null) {
                                            placeTranscriptAnchor(index + historyHeaderCount(), anchor.scrollOffset)
                                        } else {
                                            tailScroll++
                                        }
                                    }
                                }
                                attempt = 0
                                synced = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (!isCurrent()) return@launch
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
        if (!session.archived) {
            historyReady = false
            invalidateEarlierReads()
            connect()
        }
        onDispose {
            disposed = true
            generation++
            socket?.close(1000, "leave")
        }
    }

    suspend fun scrollTranscriptToEnd() {
        val last = messages.lastIndex + historyHeaderCount()
        listState.scrollToItem(last)
        val item = listState.layoutInfo.visibleItemsInfo.lastOrNull { it.index == last }
        if (item != null && listState.canScrollForward) listState.scrollBy(item.size.toFloat())
    }

    fun verifiedBookmarkLayout(allowHistoryOnly: Boolean = false): Boolean {
        val layout = listState.layoutInfo
        val verified = history ?: return false
        return historyReady && bookmarkComposed === verified && layout !== staleBookmarkLayout &&
            (messages.isNotEmpty() || (allowHistoryOnly && verified.start > 0)) &&
            layout.totalItemsCount == messages.size + historyHeaderCount() &&
            layout.viewportSize.height > 0 && layout.visibleItemsInfo.isNotEmpty()
    }

    // Reuse the normal scoped loader and cursor. Never seek from an unverified layout,
    // retry a failed bookmark read, or let a fallback overwrite the old position.
    suspend fun applySavedBookmark(bookmark: ReadingBookmark, binding: BookmarkScope): Boolean {
        val search = (bookmark as? ReadingBookmark.Anchor)?.let { ReadingBookmarkSearch(binding, it) }
        while (bookmarkOwner.active) {
            val snapshot = snapshotFlow {
                val committed = history
                when {
                    historyReady && committed != null && committed.start == 0 && messages.isEmpty() -> false
                    verifiedBookmarkLayout(allowHistoryOnly = bookmark is ReadingBookmark.Anchor) -> true
                    else -> null
                }
            }.first { it != null }
            if (snapshot != true) return false
            val page = history ?: return false
            val match = search?.match(page, messages) ?: BookmarkAnchorMatch.Missing
            val action = bookmarkOwner.next(true, match, before = page.start)
            if (action is RestoreViewportAction.ReadBefore) {
                val result = CompletableDeferred<Int?>()
                val read = startEarlier(action.cursor, result)
                val accepted = if (read == null) null else try {
                    result.await()
                } finally {
                    if (!result.isCompleted) read.cancel()
                    if (restoreEarlierJob === read) restoreEarlierJob = null
                }
                bookmarkOwner.pageFinished(action.cursor, accepted)
                continue
            }
            val didPlace = when (action) {
                RestoreViewportAction.PlaceBottom -> {
                    scrollTranscriptToEnd()
                    !listState.canScrollForward
                }
                is RestoreViewportAction.PlaceAnchor -> {
                    val dp = bookmarkOffsetDp(action.offsetUnits) ?: return false
                    val offset = with(density) { dp.dp.roundToPx() }
                    val index = action.rowIndex + historyHeaderCount()
                    listState.scrollToItem(index, offset)
                    listState.layoutInfo.visibleItemsInfo.any { it.index == index &&
                        kotlin.math.abs(it.offset + offset) <= 2 }
                }
                else -> return false
            }
            val exact = didPlace && history === page && verifiedBookmarkLayout()
            bookmarkOwner.placementFinished(exact)
            return exact && bookmarkOwner.maySave
        }
        return false
    }

    LaunchedEffect(bookmarkOwner, topHistory) {
        val binding = validBookmarkScope ?: return@LaunchedEffect
        val disk = bookmarkDisk ?: return@LaunchedEffect
        if (!restoreHold) return@LaunchedEffect
        val job = coroutineContext[Job]
        restoreJob = job
        try {
            val key = bookmarkStorageKey(binding) ?: return@LaunchedEffect
            val loaded = withContext(Dispatchers.IO) { disk.read(binding.connection) }
            val bookmark = (loaded as? BookmarkDiskRead.Ready)?.records?.get(key)
            bookmarkOwner.loaded(bookmark, loaded != BookmarkDiskRead.Unavailable)
            val applied = bookmark != null && applySavedBookmark(bookmark, binding)
            ensureActive()
            if (applied) {
                followOverride = bookmark == ReadingBookmark.Bottom
                topHistory.markPlaced()
                viewportSettled = true
            } else {
                bookmarkOwner.invalidate()
                if (bookmark is ReadingBookmark.Anchor) {
                    // The Web view does not jump on an unresolved bookmark.
                    followOverride = false
                    if (historyReady) topHistory.markPlaced()
                } else if (requestedEdge == null && messages.isNotEmpty()) tailScroll++
            }
            bookmarkCanSave = bookmarkOwner.maySave
            restoreHold = false
        } finally {
            if (restoreJob === job) restoreJob = null
        }
    }

    LaunchedEffect(bookmarkOwner, bookmarkProjection, density, topHistory) {
        val binding = validBookmarkScope ?: return@LaunchedEffect
        val disk = bookmarkDisk ?: return@LaunchedEffect
        val projection = bookmarkProjection ?: return@LaunchedEffect
        fun currentMark(): ReadingBookmark? {
            if (!bookmarkCanSave || !viewportSettled || restoreHold || requestedEdge != null ||
                listState.isScrollInProgress || historyBusy || history !== composedHistory || !verifiedBookmarkLayout()) return null
            if (followOverride != false && !listState.canScrollForward) return ReadingBookmark.Bottom
            val header = historyHeaderCount()
            val layout = listState.layoutInfo
            for (row in layout.visibleItemsInfo) {
                if (row.offset + row.size <= layout.viewportStartOffset || row.offset >= layout.viewportEndOffset) continue
                val key = messages.getOrNull(row.index - header)?.let(projection::keyOf) ?: continue
                val units = bookmarkOffsetUnits(with(density) { (-row.offset).toDp().value }) ?: continue
                return ReadingBookmark.Anchor(key, units)
            }
            return null
        }
        snapshotFlow(::currentMark).collectLatest { mark ->
            if (mark == null) return@collectLatest
            delay(180)
            if (mark != currentMark()) return@collectLatest
            withContext(Dispatchers.IO) {
                ensureActive()
                disk.store(binding, mark)
            }
        }
    }

    LaunchedEffect(client, session.cwd, session.id, session.archived, branchEpoch, topHistory, jumpSerial, tailScroll, restoreHold) {
        val edge = requestedEdge
        val newTail = handledTailScroll != tailScroll
        handledTailScroll = tailScroll
        // Changing scope restarts this effect to cancel old work, but a scope
        // change by itself is not an instruction to scroll its existing rows.
        if (messages.isEmpty() || (edge == null && (restoreHold || !newTail || historyBusy || followOverride == false))) {
            return@LaunchedEffect
        }
        val job = coroutineContext[Job]
        viewportJob = job
        try {
            if (edge == TranscriptJump.Top) {
                // Jump within the loaded list. The separate visit gate may then claim one page.
                listState.scrollToItem(0)
            } else {
                scrollTranscriptToEnd()
            }
            ensureActive()
            requestedEdge = null
            if (historyReady) {
                topHistory.markPlaced()
                if (edge != null) acceptUserBookmarkPosition()
                else if (bookmarkDisk != null) viewportSettled = true
            }
            if (edge == TranscriptJump.Top) {
                val motion = topHistory.explicitTop
                topHistory.explicitTop = null
                topHistory.claim(motion, topHistorySample(), TranscriptTopIntent.EXPLICIT_TOP,
                    historyReady, historyBusy)?.let(::loadEarlier)
            }
        } finally {
            if (viewportJob === job) viewportJob = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MobileHeader(title, listOfNotNull(
            if (status.isBashRunning) "Shell 执行中" else if (status.isStreaming) "Agent 正在运行" else null,
            if (status.isCompacting) "整理上下文" else null,
        ).joinToString(" · "), onBack) {
            IconButton(enabled = messages.isNotEmpty(), onClick = { jumpTo(TranscriptJump.Top) }) {
                Icon(Icons.Rounded.KeyboardArrowUp, "跳到已加载历史顶部")
            }
            IconButton(enabled = messages.isNotEmpty(), onClick = { jumpTo(TranscriptJump.End) }) {
                Icon(Icons.Rounded.KeyboardArrowDown, "跳到最新消息")
            }
            if (session.archived) ReloadButton(reload = ::reloadArchived)
            else MoreActions("会话选项") { close ->
                DropdownMenuItem(text = { Text("刷新会话通知") }, onClick = { close(); tray.refresh() })
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val trayHeight = (maxHeight * 0.42f).coerceAtLeast(56.dp)
            Column(Modifier.fillMaxSize()) {
                if (!session.archived) NoticeTray(tray, Modifier.heightIn(max = trayHeight))
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp).heightIn(max = 76.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()))
                }
                LazyColumn(
                    state = listState, modifier = Modifier.weight(1f).fillMaxWidth().nestedScroll(userScroll),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (historyHeaderCount() > 0) {
                        item("earlier-history") {
                            val shape = TranscriptHistoryHeaderShape(historyBusy, historyError)
                            Column(Modifier.fillMaxWidth().onSizeChanged { topHistory.measureHeader(shape, it.width, it.height) },
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                TextButton(onClick = { stopBookmarkRestore(); loadEarlier() }, enabled = historyReady && !historyBusy) {
                                    Text(if (historyBusy) "正在加载较早的消息…" else "加载较早的消息")
                                }
                                historyError?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    items(messages) { message ->
                        val record = message.privateRecord
                        if (record != null) PrivateCard(client,workspace,session,record)
                        else MessageBubble(message, client, session, status.isStreaming)
                    }
                }
                if (!session.archived) Column(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.60f)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp)) {
                    for (dialog in status.pendingDialogs) {
                        key(dialog.dialogId) {
                            DialogCard(
                                dialog = dialog,
                                onAnswer = { value ->
                                    submitDialog(dialog.dialogId) { client.chatAnswerDialog(session, dialog.dialogId, value) }
                                },
                                onCancel = {
                                    submitDialog(dialog.dialogId) { client.chatCancelDialog(session, dialog.dialogId) }
                                },
                            )
                        }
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
                }
            }
        }
        if (session.archived) {
            Text("已归档 · 只读", Modifier.padding(16.dp))
            return@Column
        }
        commandSelect?.let { select ->
            AlertDialog(
                onDismissRequest = { commandSelect = null },
                title = { SingleTitle(select.title ?: "请选择") },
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
                                    }.onSuccess(::applyCommandResult).onFailure { error = it.message }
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
        treeSnapshot?.let { tree ->
            SessionTreeDialog(tree, treeBusy, treeError, { if (!treeBusy) treeSnapshot = null }) { target, instructions, fork ->
                if (!treeBusy) {
                    treeBusy = true
                    treeError = null
                    scope.launch {
                        try {
                            if (fork) {
                                val result = client.chatForkTree(session, target)
                                if (!result.cancelled) {
                                    val next = requireNotNull(result.session)
                                    treeSnapshot = null
                                    if (next.id != session.id) onSwitchSession(next, result.promptDraft)
                                    else {
                                        result.promptDraft?.let { draft = it }
                                        refreshBranch()
                                    }
                                }
                            } else {
                                val result = client.chatNavigateTree(session, target, instructions)
                                if (!result.cancelled) {
                                    result.editorText?.let { draft = it }
                                    treeSnapshot = null
                                    refreshBranch()
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            treeError = e.message ?: "无法更新会话树"
                        } finally {
                            treeBusy = false
                        }
                    }
                }
            }
        }
        SlashCommandHints(
            query = draft,
            modifier = Modifier.padding(horizontal = 12.dp).heightIn(max = 140.dp),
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
        val active = status.isStreaming || status.isBashRunning || status.isCompacting || status.pendingMessageCount > 0
        if (active || sending || attachmentReading) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sending || attachmentReading || status.isStreaming || status.isBashRunning) {
                    CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                }
                Text(
                    when {
                        attachmentReading -> readProgress.ifBlank { "正在读取附件…" }
                        sending -> "正在发送…"
                        status.isBashRunning -> "Shell 运行中"
                        status.isStreaming -> "正在生成 · ${if (follow) "后续排队" else "允许插话"}"
                        status.isCompacting -> "正在整理上下文"
                        else -> "有待处理消息"
                    },
                    Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (active && !sending) TextButton(onClick = {
                    scope.launch {
                        runCatching { client.abort(session) }.onSuccess { watch?.cancel() }.onFailure { error = it.message }
                    }
                }) { Text("停止", color = MaterialTheme.colorScheme.error) }
            }
        }
        QueueBar(client, session, status, follow, { follow = it }, { status = it },
            { draft = if (draft.isBlank()) it else "$it\n$draft" }, { error = it })
        val folderMode = saveImages || attachments.any { !it.isInlineImage }
        if (attachments.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    attachments.forEachIndexed { i, pending ->
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(50), modifier = Modifier.heightIn(min = 34.dp)) {
                            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Info,
                                    null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(pending.name, Modifier.padding(horizontal = 6.dp),
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                IconButton(enabled = !sending && !attachmentReading,
                                    onClick = { attachments = attachments.filterIndexed { index, _ -> index != i } },
                                    modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Close, "移除附件 ${pending.name}", Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = attachments.all { it.isInlineImage }, onClick = { saveImages = !saveImages }) {
                        Text(if (folderMode) "保存到工作区后引用" else "内联图片")
                    }
                    if (folderMode) OutlinedTextField(folder, { folder = it }, singleLine = true,
                        modifier = Modifier.weight(1f), label = { Text("保存目录（留空使用服务器默认）") })
                }
            }
        }
        if (attachments.isEmpty() && isShellInput(draft)) {
            Text(if (draft.trimStart().startsWith("!!")) "执行 Shell · 不加入上下文" else "执行 Shell · 加入上下文")
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { showModels = true },
                modifier = Modifier.weight(1f),
            ) {
                Text("模型 · ${status.modelLabel ?: "选择模型"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { showThinking = true },
                modifier = Modifier.weight(1f),
            ) {
                Text("思考 · ${status.thinkingLevel ?: "自动"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        MessageComposer(
            draft, { draft = it }, sending, attachmentReading, attachments.isNotEmpty(),
            onAttach = { if (attachmentReading) cancelAttachmentRead() else pickAttachment.launch("*/*") },
            onSend = send@{
                if (sending || attachmentReading) return@send
                val text = draft.trim()
                val sentAttachments = attachments
                val destination = folder.trim().ifBlank { null }
                val command = text.startsWith("/") && sentAttachments.isEmpty()
                val shell = isShellInput(text) && sentAttachments.isEmpty()
                val behavior = when {
                    status.isCompacting -> "followUp"
                    !status.isStreaming -> null
                    follow -> "followUp"
                    else -> "steer"
                }
                draft = ""
                attachments = emptyList()
                sending = true
                scope.launch {
                    var savedToFolder = false
                    var retryText = text
                    runCatching {
                        when {
                            command -> applyCommandResult(client.chatRunCommand(session, text))
                            shell -> client.shell(session, text)
                            sentAttachments.isEmpty() -> client.prompt(session, text, streamingBehavior = behavior)
                            else -> {
                                val payload = org.json.JSONArray()
                                sentAttachments.forEach {
                                    payload.put(it.toJson(if (it.mimeType in INLINE_IMAGE_MIME_TYPES) "image" else "file"))
                                }
                                if (!folderMode) client.prompt(session, text, attachments = payload, streamingBehavior = behavior)
                                else {
                                    val saved = client.saveAttachments(session, payload, folder = destination)
                                    require(saved.size == sentAttachments.size && saved.all { it.path.isNotBlank() }) {
                                        "附件保存失败：请核对服务器返回的文件"
                                    }
                                    val refs = saved.joinToString(" ") { file ->
                                        if (file.path.contains(' ')) "@\"${file.path}\"" else "@${file.path}"
                                    }
                                    retryText = if (text.isBlank()) refs else "$text\n\n$refs"
                                    savedToFolder = true
                                    client.prompt(session, retryText, streamingBehavior = behavior)
                                }
                            }
                        }
                    }.onSuccess {
                        if (!command && !shell) watch?.start()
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
                        if (draft.isBlank()) draft = retryText
                        if (attachments.isEmpty() && !savedToFolder) attachments = sentAttachments
                    }
                    sending = false
                }
            },
        )
    }
}

/** 送信待ちの添付。inline 画像かどうかは上流の対応形式・サイズ上限で判定する。 */
internal suspend fun readAttachment(
    resolver: android.content.ContentResolver, uri: android.net.Uri, remaining: Long,
): PendingAttachment {
    val mime = resolver.getType(uri) ?: "application/octet-stream"
    val name = queryDisplayName(resolver, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
    val bytes = requireNotNull(resolver.openInputStream(uri)) { "无法读取文件" }.use { stream ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val read = stream.read(buffer)
            if (read < 0) break
            require(out.size().toLong() + read <= remaining) { "本次附件合计超过 10 MiB" }
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }
    return PendingAttachment(name, mime, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
}

internal data class PendingAttachment(
    val name: String,
    val mimeType: String,
    val base64: String,
) {
    /** 上流 SUPPORTED_IMAGE_MIME_TYPES かつ base64 4.5MB 以内なら prompt へ直接載せられる。 */
    val byteCount: Int get() = base64.length / 4 * 3 - base64.takeLast(2).count { it == '=' }
    val isInlineImage: Boolean
        get() = mimeType in INLINE_IMAGE_MIME_TYPES &&
            byteCount <= MAX_INLINE_IMAGE_BASE64_BYTES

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
internal fun applyFinalMessage(messages: MutableList<ChatMessage>, raw: JSONObject) {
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
        val privateId = parsed.privateRecord?.requestId
        if (privateId != null) {
            val existing = messages.indexOfLast { it.privateRecord?.requestId == privateId }
            if (existing >= 0) messages[existing] = finished else messages += finished
            return
        }
        val entryId = parsed.entryId
        val index = if (entryId != null) {
            messages.indexOfLast { it.entryId == entryId }
        } else {
            // entryId 無しの回显は直近の同ロール・同文行を正式行で置換する。
            val last = messages.lastOrNull()
            if (last != null && last.role == parsed.role && last.entryId == null &&
                last.parts == parts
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

internal fun appendDelta(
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
private fun MessageBubble(message: ChatMessage, client: PiWebClient, session: SessionInfo, isStreaming: Boolean) {
    val isUser = message.role == "user"
    val roleLabel = when (message.role) {
        "assistant" -> "Pi"
        "custom" -> message.customLabel ?: "插件消息"
        "toolResult", "tool" -> "工具"
        else -> message.role
    }
    if (isUser) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                modifier = Modifier.widthIn(max = maxWidth * 0.86f),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                    Text("你", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    for (part in message.parts) {
                        if (part.kind == PartKind.IMAGE) SessionImagePart(client, session, part.image)
                        else MarkdownText(part.text)
                    }
                }
            }
        }
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(roleLabel, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                if (message.role == "assistant" && isStreaming && message.streamId != null) Text("处理中", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
            for ((index, part) in message.parts.withIndex()) {
                when (part.kind) {
                    PartKind.IMAGE -> SessionImagePart(client, session, part.image)
                    PartKind.THINKING -> DisclosurePart(
                        "思考${if (part.text.isBlank()) "" else " · ${part.text.lineSequence().firstOrNull().orEmpty().take(42)}"}",
                        part.text, Icons.Rounded.Info,
                        "thinking-${message.entryId ?: message.streamId}-$index",
                    )
                    PartKind.TOOL_CALL, PartKind.TOOL_RESULT -> DisclosurePart(
                        "${if (part.kind == PartKind.TOOL_CALL) "调用" else "结果"} · ${part.toolName ?: "工具"}",
                        part.text,
                        Icons.Rounded.Build,
                        "tool-${message.entryId ?: message.streamId}-$index",
                    )
                    else -> MarkdownText(part.text)
                }
            }
        }
    }
}

@Composable
private fun DisclosurePart(label: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, key: String) {
    var expanded by remember(key) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.secondary)
                Text(label, Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    if (expanded) "收起" else "展开", Modifier.size(19.dp))
            }
            if (expanded) Text(text.ifBlank { "暂无内容" }, fontSize = 12.sp, lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp))
        }
    }
}
