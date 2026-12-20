package org.viosonlee.piweb.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.TerminalApi
import org.viosonlee.piweb.api.TerminalConnection
import org.viosonlee.piweb.api.TerminalInfo
import org.viosonlee.piweb.api.TerminalGeometry
import org.viosonlee.piweb.api.TerminalReconnectBackoff
import org.viosonlee.piweb.api.TerminalOutputFrame

private const val MAX_PENDING_VT_OUTPUT = 512 * 1024
private const val MAX_PENDING_VT_FRAMES = 4096
private const val MAX_TERMINAL_COPY = 192 * 1024

private data class RetryTerminal(val id: String, val generation: Int, val delayMillis: Long)

/**
 * ワークスペースのターミナル画面。
 * 上流は workspace スコープ必須のため projectId / workspaceId を受け取る。
 */
@Composable
fun TerminalScreen(
    client: PiWebClient,
    projectId: String,
    workspaceId: String,
    workspacePath: String,
    initialTerminalId: String? = null,
    onTerminalSelected: (String?) -> Unit = {},
    initialTerminalMissingLabel: String = "原任务终端已不可用，请刷新后重试",
    verifyCurrentScope: (suspend () -> Boolean)? = null,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val api = remember(client, projectId, workspaceId) {
        TerminalApi(client, projectId, workspaceId)
    }
    val terminals = remember { mutableStateListOf<TerminalInfo>() }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var directInput by remember(api) { mutableStateOf(false) }
    var connection by remember { mutableStateOf<TerminalConnection?>(null) }
    var connectionReady by remember { mutableStateOf(false) }
    var attachKey by remember { mutableStateOf(0) }
    var scheduledRetry by remember(api) { mutableStateOf<RetryTerminal?>(null) }
    val backoff = remember(api) { TerminalReconnectBackoff() }
    var replacingOutput by remember(api) { mutableStateOf(false) }
    var geometry by remember(api) { mutableStateOf(TerminalGeometry.Unmeasured) }
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("terminal-ui", 0) }
    var softKeyPreference by remember(preferences) {
        mutableStateOf<Boolean?>(if (preferences.contains("soft-keys")) preferences.getBoolean("soft-keys", true) else null)
    }
    val showSoftKeys = softKeyPreference ?: (LocalConfiguration.current.screenWidthDp <= 760)
    var copySnapshot by remember(api) { mutableStateOf<TerminalCopySnapshot?>(null) }
    var copyRevision by remember(api) { mutableStateOf(0) }
    val vt = remember(api) {
        RemoteVtTerminal(TerminalGeometry.Unmeasured) { reply ->
            // As on the Web, copy mode is inert even for renderer-generated replies.
            if (copySnapshot == null) connection?.takeIf { it.isReady }?.sendInput(reply)
        }
    }

    val attachEpoch = remember(api) { UiRequestEpoch() }
    val listEpoch = remember(api) { UiRequestEpoch() }
    var changing by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf<TerminalInfo?>(null) }

    fun invalidateConnection() {
        // Compose の再構成より先に、現在の画面から古い通知を遮断する。
        attachEpoch.advance()
        scheduledRetry = null
        connection?.close()
        connection = null
        connectionReady = false
    }

    fun selectTerminal(id: String?) {
        if (selectedId == id) return
        invalidateConnection()
        backoff.reset()
        replacingOutput = false
        draft = ""
        copySnapshot = null
        vt.reset()
        status = null
        error = null
        selectedId = id
        onTerminalSelected(id)
        // A → B → A が一度の再構成にまとまっても接続を作り直す。
        attachKey++
    }

    fun leave() {
        invalidateConnection()
        onBack()
    }

    fun back() {
        if (copySnapshot != null) copySnapshot = null else leave()
    }

    fun refreshCopy() {
        copySnapshot = vt.copySnapshot()
        copyRevision++
    }

    fun copyAll(snapshot: TerminalCopySnapshot) {
        val text = snapshot.text
        if (text.length > MAX_TERMINAL_COPY) error = "终端输出过长，可长按选择一部分复制"
        else if (text.isNotEmpty()) context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("终端输出", text))
    }

    fun sendLocalInput(bytes: String): Boolean {
        val channel = connection
        if (bytes.isEmpty()) return true
        val sent = copySnapshot == null && vt.acceptsLocalInput && connectionReady &&
            !changing && channel?.isReady == true && channel.sendInput(bytes)
        if (!sent) error = "终端尚未就绪，输入未发送"
        return sent
    }

    BackHandler { back() }

    suspend fun scopeAvailable(): Boolean = verifyCurrentScope?.invoke() ?: true

    suspend fun refreshList(isCurrent: () -> Boolean = { true }) {
        val ticket = listEpoch.advance()
        try {
            if (!scopeAvailable()) {
                if (listEpoch.current(ticket) && isCurrent()) {
                    selectTerminal(null)
                    terminals.clear()
                    error = "执行任务的工作区已不可用"
                }
                return
            }
            if (!listEpoch.current(ticket) || !isCurrent()) return
            val list = api.list()
            if (listEpoch.current(ticket) && isCurrent()) {
                val idCounts = list.groupingBy { it.id }.eachCount()
                val verified = list.filter { it.id.isNotBlank() && idCounts[it.id] == 1 }
                terminals.clear()
                terminals += verified
                if (initialTerminalId != null && (selectedId == null || verified.none { it.id == selectedId })) {
                    if (verified.any { it.id == initialTerminalId }) selectTerminal(initialTerminalId)
                    else {
                        val hadSelection = selectedId != null
                        selectTerminal(null)
                        if (!hadSelection) onTerminalSelected(null)
                        error = initialTerminalMissingLabel
                    }
                } else if (verified.none { it.id == selectedId }) selectTerminal(
                    verified.firstOrNull { !it.exited }?.id ?: verified.firstOrNull()?.id,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (listEpoch.current(ticket) && isCurrent()) error = e.message
        }
    }

    LaunchedEffect(api) { refreshList() }
    LaunchedEffect(scheduledRetry) {
        val retry = scheduledRetry ?: return@LaunchedEffect
        delay(retry.delayMillis)
        if (scheduledRetry == retry && selectedId == retry.id && attachKey == retry.generation) {
            invalidateConnection()
            api.refreshRevisionOnNextAttach()
            replacingOutput = true
            attachKey++
        }
    }

    // 通知を受け取った時点ではなく、Main で状態反映する時点で世代を確認する。
    DisposableEffect(api, selectedId, attachKey) {
        val terminalId = selectedId
        if (terminalId == null) {
            onDispose { }
        } else {
            val token = attachEpoch.advance()
            fun isCurrent() = attachEpoch.current(token)
            var conn: TerminalConnection? = null
            var ended = false
            val replacing = replacingOutput
            val generation = attachKey
            val bufferedOutput = ArrayDeque<TerminalOutputFrame>()
            var bufferedSize = 0
            var bufferExceeded = false
            var readyForOutput = false
            error = null
            status = if (replacing) "正在重新连接…" else "连接中…"
            connectionReady = false

            fun finish(message: String) {
                ended = true
                status = message
                connectionReady = false
                connection = null
                conn?.close()
            }

            fun retryAfterFailure() {
                scheduledRetry = RetryTerminal(terminalId, generation, backoff.nextDelayMillis())
            }

            suspend fun checkAfterCleanClose() {
                try {
                    if (!scopeAvailable()) {
                        if (isCurrent()) finish("执行任务的工作区已不可用")
                        return
                    }
                    if (!isCurrent()) return
                    val list = api.list()
                    if (!isCurrent()) return
                    val current = list.firstOrNull { it.id == terminalId }
                    if (current == null || current.exited) {
                        status = if (current == null) "此终端不再可用" else "已结束"
                        if (current != null) {
                            val index = terminals.indexOfFirst { it.id == terminalId }
                            if (index >= 0) terminals[index] = current
                        }
                        return
                    }
                    scheduledRetry = RetryTerminal(terminalId, generation, 0)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isCurrent()) retryAfterFailure()
                }
            }

            val job = scope.launch {
                try {
                    if (!scopeAvailable()) {
                        if (isCurrent()) finish("执行任务的工作区已不可用")
                        return@launch
                    }
                    if (!isCurrent()) return@launch
                    val initialGeometry = geometry
                    val attached = api.attach(
                        terminalId = terminalId,
                        cols = initialGeometry.cols,
                        rows = initialGeometry.rows,
                        onOutputFrame = { frame ->
                            scope.launch {
                                if (isCurrent() && !ended) {
                                    if (readyForOutput) vt.append(frame, connectionReady)
                                    else if (!bufferExceeded) {
                                        if (bufferedOutput.size < MAX_PENDING_VT_FRAMES &&
                                            frame.data.length <= MAX_PENDING_VT_OUTPUT - bufferedSize) {
                                            bufferedOutput.addLast(frame)
                                            bufferedSize += frame.data.length
                                        } else {
                                            // A damaged prefix must not be rendered as a valid VT state.
                                            bufferExceeded = true
                                            bufferedOutput.clear()
                                        }
                                    }
                                }
                            }
                        },
                        onExit = { code ->
                            scope.launch {
                                if (isCurrent() && !ended) {
                                    finish("已结束" + (code?.let { " (exit $it)" } ?: ""))
                                    refreshList(::isCurrent)
                                }
                            }
                        },
                        onError = { message -> scope.launch { if (isCurrent() && !ended) error = message } },
                        onClosed = {},
                        onCloseDetails = { closure ->
                            scope.launch {
                                if (isCurrent() && !ended) {
                                    when {
                                        closure.requiresAuthentication -> finish("终端连接需要重新认证")
                                        closure.wasClean -> {
                                            finish("正在检查终端是否仍在运行…")
                                            checkAfterCleanClose()
                                        }
                                        else -> {
                                            finish("连接断开，等待重连…")
                                            retryAfterFailure()
                                        }
                                    }
                                }
                            }
                        },
                        onReady = {
                            scope.launch {
                                if (isCurrent() && !ended) {
                                    if (bufferExceeded) {
                                        finish("终端连接未就绪")
                                        error = "终端在连接确认前发来的输出过多，请手动重新连接"
                                        return@launch
                                    }
                                    if (!readyForOutput) {
                                        if (replacing) vt.reset()
                                        // Frames received before ready may rebuild the screen but cannot send replies.
                                        bufferedOutput.forEach { vt.append(it, connected = false) }
                                        bufferedOutput.clear()
                                        bufferedSize = 0
                                        readyForOutput = true
                                    }
                                    backoff.reset()
                                    connectionReady = true
                                    status = "已连接"
                                }
                            }
                        },
                    )
                    if (isCurrent() && !ended) {
                        conn = attached
                        connection = attached
                        // manifest の取得中に変わったサイズも、新しい接続に引き継ぐ。
                        attached.sendResize(geometry.cols, geometry.rows)
                    } else {
                        attached.close()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isCurrent() && !ended) {
                        finish("连接失败，等待重连…")
                        error = e.message
                        retryAfterFailure()
                    }
                }
            }
            onDispose {
                attachEpoch.invalidate(token)
                job.cancel()
                conn?.close()
                if (connection === conn) connection = null
            }
        }
    }

    fun createTerminal() {
        if (changing) return
        changing = true
        listEpoch.advance()
        scope.launch {
            try {
                val size = geometry
                if (!scopeAvailable()) {
                    error = "执行任务的工作区已不可用"
                    return@launch
                }
                val created = api.create(size.cols, size.rows)
                listEpoch.advance()
                terminals.removeAll { it.id == created.id }
                terminals.add(created)
                selectTerminal(created.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            } finally {
                changing = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        MobileHeader("终端", workspacePath, ::back) {
            if (copySnapshot == null) TextButton(enabled = selectedId != null, onClick = ::refreshCopy) {
                Text("选择复制", fontSize = 12.sp)
            }
            ReloadButton(!changing) { scope.launch { refreshList() } }
            IconButton(enabled = !changing, onClick = ::createTerminal) { Icon(Icons.Rounded.Add, "新建终端") }
        }

        val current = terminals.firstOrNull { it.id == selectedId }
        if (current != null || terminals.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(enabled = !changing, onClick = { picker = true }, modifier = Modifier.fillMaxWidth()) {
                        SingleTitle(current?.let { it.name.ifBlank { it.id } } ?: "选择已有终端", Modifier.weight(1f))
                        Icon(Icons.Rounded.KeyboardArrowDown, "切换终端")
                    }
                    DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                        terminals.forEach { terminal ->
                            DropdownMenuItem(
                                text = { SingleTitle(terminal.name.ifBlank { terminal.id } + if (terminal.exited) "（已结束）" else "") },
                                onClick = { picker = false; selectTerminal(terminal.id) },
                            )
                        }
                    }
                }
                if (current != null) TextButton(enabled = !changing, onClick = { closing = current }) {
                    Text("关闭终端", color = MaterialTheme.colorScheme.error, maxLines = 1)
                }
            }
        } else if (!changing) {
            Button(onClick = ::createTerminal) { Text("新建终端") }
        }

        closing?.let { target ->
            AlertDialog(
                onDismissRequest = { closing = null },
                title = { Text("关闭终端？") },
                text = { Column {
                    SingleTitle(target.name.ifBlank { target.id })
                    Text("将结束此终端及其正在运行的命令。只想暂时离开时，请使用返回。")
                } },
                dismissButton = { TextButton(onClick = { closing = null }) { Text("取消") } },
                confirmButton = {
                    TextButton(onClick = {
                        closing = null
                        changing = true
                        listEpoch.advance()
                        scope.launch {
                            try {
                                if (!scopeAvailable()) {
                                    error = "执行任务的工作区已不可用"
                                    return@launch
                                }
                                api.close(target.id)
                                listEpoch.advance()
                                terminals.removeAll { it.id == target.id }
                                if (selectedId == target.id) selectTerminal(
                                    terminals.firstOrNull { !it.exited }?.id ?: terminals.firstOrNull()?.id,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message ?: "关闭失败，请重试"
                            } finally {
                                changing = false
                            }
                        }
                    }) { Text("确认关闭", color = MaterialTheme.colorScheme.error) }
                },
            )
        }

        val terminalIsRunning = current?.exited == false
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(status.orEmpty(), Modifier.weight(1f), fontSize = 12.sp)
            if (terminalIsRunning && copySnapshot == null) {
                TextButton(onClick = {
                    val enabled = !showSoftKeys
                    softKeyPreference = enabled
                    preferences.edit().putBoolean("soft-keys", enabled).apply()
                }) { Text(if (showSoftKeys) "隐藏软键" else "显示软键", fontSize = 12.sp) }
                TextButton(onClick = {
                    invalidateConnection()
                    backoff.reset()
                    api.refreshRevisionOnNextAttach()
                    replacingOutput = true
                    attachKey++
                }) { Text("重新连接", fontSize = 12.sp) }
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }

        val frozen = copySnapshot
        if (frozen != null) {
            TerminalCopyView(frozen, copyRevision, ::refreshCopy, { copyAll(frozen) }, { copySnapshot = null },
                Modifier.weight(1f).fillMaxWidth())
            return@Column
        }

        val renderer = rememberRemoteVtRenderer()
        val paddingPx = with(LocalDensity.current) { 4.dp.roundToPx() }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val measured = if (constraints.hasBoundedWidth && constraints.hasBoundedHeight)
                TerminalGeometry.measure(constraints.maxWidth, constraints.maxHeight, paddingPx,
                    renderer.fontWidth, renderer.fontLineSpacing.toFloat())
            else null
            LaunchedEffect(measured) {
                if (measured != null && measured.cols >= 2 && measured.rows >= 2) {
                    geometry = measured
                    vt.resize(measured)
                    connection?.sendResize(measured.cols, measured.rows)
                }
            }
            RemoteVtViewport(vt, renderer, Modifier.fillMaxSize())
        }

        HorizontalDivider()

        if (terminalIsRunning && showSoftKeys) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TerminalSoftKey.entries.forEach { key ->
                    OutlinedButton(
                        onClick = { sendLocalInput(key.sequence(vt.emulator.isCursorKeysApplicationMode)) },
                        enabled = connection?.isReady == true,
                        modifier = Modifier.semantics { contentDescription = key.description },
                    ) { Text(key.label, fontSize = 12.sp) }
                }
            }
        }

        if (directInput) {
            val inputAttachment = attachKey
            val inputTerminal = selectedId
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                key(api, inputTerminal, inputAttachment) {
                    AndroidView(
                        factory = { TerminalDirectInputView(it).apply { contentDescription = "终端直接输入" } },
                        update = { view ->
                            val canSend = connectionReady && !changing && inputTerminal != null
                            if (view.isEnabled && !canSend) view.abandonInput()
                            view.isEnabled = canSend
                            view.cursorApplication = { vt.emulator.isCursorKeysApplicationMode }
                            view.keypadApplication = { vt.emulator.isKeypadApplicationMode }
                            view.sendBytes = { bytes ->
                                if (inputAttachment != attachKey || inputTerminal != selectedId || !directInput) false
                                else sendLocalInput(bytes)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(enabled = connectionReady && !changing, onClick = {
                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                    val text = if (clip != null && clip.itemCount > 0) {
                        // Do not resolve URI/intent clipboard items into text.
                        clip.getItemAt(0).text?.toString()
                    } else null
                    if (text != null && text.length <= MAX_TERMINAL_COPY) sendLocalInput(vt.pasteSequence(text))
                    else if (text != null) error = "剪贴板文字过长，未粘贴"
                }) { Text("粘贴") }
                TextButton(onClick = { directInput = false }) { Text("命令输入") }
            }
        } else Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("命令") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(
                enabled = connectionReady && !changing,
                onClick = {
                    if (sendLocalInput(draft + "\r")) draft = ""
                },
            ) { Text("发送") }
            TextButton(enabled = terminalIsRunning, onClick = { directInput = true }) { Text("直接输入") }
        }
    }
}
