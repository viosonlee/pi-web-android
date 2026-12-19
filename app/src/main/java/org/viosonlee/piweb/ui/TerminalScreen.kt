package org.viosonlee.piweb.ui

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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

private const val MAX_OUTPUT_CHARS = 200_000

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
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val api = remember(client, projectId, workspaceId) {
        TerminalApi(client, projectId, workspaceId)
    }
    val terminals = remember { mutableStateListOf<TerminalInfo>() }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var connection by remember { mutableStateOf<TerminalConnection?>(null) }
    var connectionReady by remember { mutableStateOf(false) }
    var attachKey by remember { mutableStateOf(0) }
    var scheduledRetry by remember(api) { mutableStateOf<RetryTerminal?>(null) }
    val backoff = remember(api) { TerminalReconnectBackoff() }
    var replacingOutput by remember(api) { mutableStateOf(false) }
    var geometry by remember(api) { mutableStateOf(TerminalGeometry.Unmeasured) }
    val scrollState = rememberScrollState()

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
        output = ""
        status = null
        error = null
        selectedId = id
        // A → B → A が一度の再構成にまとまっても接続を作り直す。
        attachKey++
    }

    fun leave() {
        invalidateConnection()
        onBack()
    }

    BackHandler { leave() }

    suspend fun refreshList(isCurrent: () -> Boolean = { true }) {
        val ticket = listEpoch.advance()
        try {
            val list = api.list()
            if (listEpoch.current(ticket) && isCurrent()) {
                terminals.clear()
                terminals += list
                if (list.none { it.id == selectedId }) selectTerminal(
                    list.firstOrNull { !it.exited }?.id ?: list.firstOrNull()?.id,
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
            var bufferedOutput = ""
            var readyForOutput = !replacing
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
                    val initialGeometry = geometry
                    val attached = api.attach(
                        terminalId = terminalId,
                        cols = initialGeometry.cols,
                        rows = initialGeometry.rows,
                        onOutput = { chunk ->
                            scope.launch {
                                if (isCurrent() && !ended) {
                                    if (readyForOutput) output = (output + chunk).takeLast(MAX_OUTPUT_CHARS)
                                    else bufferedOutput = (bufferedOutput + chunk).takeLast(MAX_OUTPUT_CHARS)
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
                                    if (!readyForOutput) {
                                        output = bufferedOutput
                                        bufferedOutput = ""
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

    LaunchedEffect(output) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun createTerminal() {
        if (changing) return
        changing = true
        listEpoch.advance()
        scope.launch {
            try {
                val size = geometry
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
        MobileHeader("终端", workspacePath, ::leave) {
            ReloadButton(!changing) { scope.launch { refreshList() } }
            IconButton(enabled = !changing, onClick = ::createTerminal) { Icon(Icons.Rounded.Add, "新建终端") }
        }

        val current = terminals.firstOrNull { it.id == selectedId }
        if (current != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(enabled = !changing, onClick = { picker = true }, modifier = Modifier.fillMaxWidth()) {
                        SingleTitle(current.name.ifBlank { current.id }, Modifier.weight(1f))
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
                TextButton(enabled = !changing, onClick = { closing = current }) {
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

        status?.let { Text(it, fontSize = 12.sp) }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }

        val density = LocalDensity.current
        val cellMeasurer = rememberTextMeasurer()
        val terminalPadding = 4.dp
        val terminalTextStyle = remember {
            TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
        }
        val columnPx = remember(cellMeasurer, density, terminalTextStyle) {
            // 複数文字を測り、ピクセル丸めの影響を抑える。
            cellMeasurer.measure("0000000000", terminalTextStyle, softWrap = false, maxLines = 1).size.width / 10f
        }
        val linePx = with(density) { 16.sp.toPx() }
        val paddingPx = with(density) { terminalPadding.roundToPx() }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val measured = if (constraints.hasBoundedWidth && constraints.hasBoundedHeight)
                TerminalGeometry.measure(constraints.maxWidth, constraints.maxHeight, paddingPx, columnPx, linePx)
            else null
            LaunchedEffect(measured) {
                if (measured != null) {
                    geometry = measured
                    connection?.sendResize(measured.cols, measured.rows)
                }
            }
            Text(
                text = if (output.isBlank()) androidx.compose.ui.text.AnnotatedString("（暂无输出）") else ansiAnnotated(output),
                style = terminalTextStyle,
                modifier = Modifier.fillMaxSize().verticalScroll(scrollState).padding(terminalPadding),
            )
        }

        HorizontalDivider()

        // 制御キー行
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val keys = listOf(
                "Ctrl-C" to "\u0003",
                "Ctrl-D" to "\u0004",
                "Ctrl-Z" to "\u001A",
                "Ctrl-L" to "\u000C",
                "Tab" to "\t",
                "Esc" to "\u001B",
                "↑" to "\u001B[A",
                "↓" to "\u001B[B",
                "←" to "\u001B[D",
                "→" to "\u001B[C",
            )
            keys.forEach { (label, sequence) ->
                OutlinedButton(onClick = { connection?.sendInput(sequence) }, enabled = connection?.isReady == true) {
                    Text(label, fontSize = 12.sp)
                }
            }
            OutlinedButton(enabled = terminals.any { it.id == selectedId && !it.exited }, onClick = {
                invalidateConnection()
                backoff.reset()
                api.refreshRevisionOnNextAttach()
                replacingOutput = true
                attachKey++
            }) { Text("重新连接", fontSize = 12.sp) }

        }

        Row(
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
                    if (connection?.sendInput(draft + "\r") == true) draft = ""
                    else error = "终端未连接，命令未发送"
                },
            ) { Text("发送") }
        }
    }
}

private val SGR_COLORS = mapOf(
    30 to 0xFF000000, 31 to 0xFFF87171, 32 to 0xFF4ADE80, 33 to 0xFFFBBF24,
    34 to 0xFF60A5FA, 35 to 0xFFE879F9, 36 to 0xFF22D3EE, 37 to 0xFFE6EDF3,
    90 to 0xFF9FB0C1, 91 to 0xFFFCA5A5, 92 to 0xFF86EFAC, 93 to 0xFFFDE68A,
    94 to 0xFF93C5FD, 95 to 0xFFF0ABFC, 96 to 0xFF67E8F9, 97 to 0xFFFFFFFF,
)

/** xterm 256 色パレット。16-231 は 6x6x6、232-255 はグレースケール。 */
private fun xterm256Color(index: Int): Long = when {
    index in 0..7 -> SGR_COLORS.getValue(30 + index)
    index in 8..15 -> SGR_COLORS.getValue(90 + index - 8)
    index in 16..231 -> {
        val levels = intArrayOf(0, 95, 135, 175, 215, 255)
        val n = index - 16
        val r = levels[n / 36]
        val g = levels[(n / 6) % 6]
        val b = levels[n % 6]
        0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }
    index in 232..255 -> {
        val v = 8 + (index - 232) * 10
        0xFF000000L or (v.toLong() shl 16) or (v.toLong() shl 8) or v.toLong()
    }
    else -> 0xFFE6EDF3
}

private data class AnsiStyle(
    val foreground: Long? = null,
    val background: Long? = null,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
)

/**
 * ANSI SGR を AnnotatedString へ変換する。
 * CSI 以外（OSC / DCS 等の文字列シーケンス、文字セット指定）は内容ごと剥がす。
 * 拡張色 38;2;r;g;b / 38;5;n（背景 48 も同様）はグループ単位で処理し、
 * 後続パラメータを独立した SGR と誤解しない。
 * \r は改行ではなく行頭へ戻って上書きする。
 */
private fun ansiAnnotated(raw: String): androidx.compose.ui.text.AnnotatedString {
    val lines = mutableListOf<MutableList<Pair<Char, AnsiStyle>>>()
    var line = mutableListOf<Pair<Char, AnsiStyle>>()
    lines += line
    var column = 0
    var style = AnsiStyle()

    fun putChar(c: Char) {
        while (line.size < column) line += ' ' to AnsiStyle()
        if (column < line.size) line[column] = c to style else line += c to style
        column++
    }

    fun applySgr(params: String) {
        // コロン形式（38:5:n / 38:2:r:g:b / 38:2::r:g:b）もセミコロン形式へ寄せる。
        val codes = mutableListOf<Int>()
        for (token in params.split(';')) {
            if (token.contains(':')) {
                val parts = token.split(':')
                val nums = parts.map { it.toIntOrNull() }
                if ((nums.firstOrNull() == 38 || nums.firstOrNull() == 48) &&
                    nums.getOrNull(1) == 2 && parts.size >= 6
                ) {
                    // 38:2:<colorspace>:r:g:b の colorspace を落とす。
                    codes += listOfNotNull(nums[0], 2, nums[3], nums[4], nums[5])
                } else {
                    codes += nums.map { it ?: 0 }
                }
            } else {
                codes += token.toIntOrNull() ?: 0
            }
        }
        if (codes.isEmpty()) codes += 0
        var i = 0
        while (i < codes.size) {
            val code = codes[i]
            when {
                code == 0 -> style = AnsiStyle()
                code == 1 -> style = style.copy(bold = true)
                code == 2 -> style = style.copy(dim = true)
                code == 3 -> style = style.copy(italic = true)
                code == 4 -> style = style.copy(underline = true)
                code == 22 -> style = style.copy(bold = false, dim = false)
                code == 23 -> style = style.copy(italic = false)
                code == 24 -> style = style.copy(underline = false)
                code in SGR_COLORS -> style = style.copy(foreground = SGR_COLORS[code])
                code == 39 -> style = style.copy(foreground = null)
                code in 40..47 || code in 100..107 ->
                    style = style.copy(background = SGR_COLORS[code - 10])
                code == 49 -> style = style.copy(background = null)
                code == 38 || code == 48 -> {
                    // 拡張色は後続パラメータごと消費する。壊れた形式でも串色させない。
                    val mode = codes.getOrNull(i + 1)
                    val color: Long?
                    when (mode) {
                        5 -> {
                            color = codes.getOrNull(i + 2)?.let { xterm256Color(it) }
                            i += 2
                        }
                        2 -> {
                            val r = codes.getOrNull(i + 2)
                            val g = codes.getOrNull(i + 3)
                            val b = codes.getOrNull(i + 4)
                            color = if (r != null && g != null && b != null) {
                                0xFF000000L or
                                    (r.coerceIn(0, 255).toLong() shl 16) or
                                    (g.coerceIn(0, 255).toLong() shl 8) or
                                    b.coerceIn(0, 255).toLong()
                            } else {
                                null
                            }
                            i += 4
                        }
                        else -> color = null
                    }
                    if (color != null) {
                        style = if (code == 38) {
                            style.copy(foreground = color)
                        } else {
                            style.copy(background = color)
                        }
                    }
                }
                else -> Unit
            }
            i++
        }
    }

    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            c == '\u001B' && i + 1 < raw.length -> {
                when (raw[i + 1]) {
                    '[' -> {
                        // CSI: パラメータ 0x30-0x3F、中間 0x20-0x2F、終端 0x40-0x7E。
                        var j = i + 2
                        while (j < raw.length && raw[j] in '0'..'?') j++
                        val params = raw.substring(i + 2, j)
                        while (j < raw.length && raw[j] in ' '..'/') j++
                        if (j >= raw.length) {
                            i = raw.length
                        } else {
                            if (raw[j] == 'm') applySgr(params)
                            i = j + 1
                        }
                    }
                    ']', 'P', 'X', '^', '_' -> {
                        // OSC / DCS / SOS / PM / APC: BEL か ST (ESC \\) まで内容ごと捨てる。
                        var j = i + 2
                        var terminated = false
                        while (j < raw.length) {
                            if (raw[j] == '\u0007') {
                                j++
                                terminated = true
                                break
                            }
                            if (raw[j] == '\u001B' && j + 1 < raw.length && raw[j + 1] == '\\') {
                                j += 2
                                terminated = true
                                break
                            }
                            j++
                        }
                        i = if (terminated) j else raw.length
                    }
                    else -> {
                        // 文字セット指定など: 中間バイト列 + 終端 1 文字を捨てる。
                        var j = i + 1
                        while (j < raw.length && raw[j] in ' '..'/') j++
                        i = minOf(j + 1, raw.length)
                    }
                }
            }
            c == '\r' -> {
                // CRLF は改行として扱い、単独の \r は行頭へ戻って上書きする。
                if (i + 1 < raw.length && raw[i + 1] == '\n') {
                    line = mutableListOf()
                    lines += line
                    column = 0
                    i += 2
                } else {
                    column = 0
                    i++
                }
            }
            c == '\n' -> {
                line = mutableListOf()
                lines += line
                column = 0
                i++
            }
            c == '\b' -> {
                if (column > 0) column--
                i++
            }
            c == '\t' -> {
                val spaces = 8 - (column % 8)
                repeat(spaces) { putChar(' ') }
                i++
            }
            c < ' ' || c == '\u007F' -> i++
            else -> {
                putChar(c)
                i++
            }
        }
    }

    val builder = androidx.compose.ui.text.AnnotatedString.Builder()
    lines.forEachIndexed { lineIndex, chars ->
        if (lineIndex > 0) builder.append("\n")
        var runStart = 0
        while (runStart < chars.size) {
            var runEnd = runStart + 1
            while (runEnd < chars.size && chars[runEnd].second == chars[runStart].second) {
                runEnd++
            }
            val runStyle = chars[runStart].second
            builder.pushStyle(
                androidx.compose.ui.text.SpanStyle(
                    color = runStyle.foreground
                        ?.let { androidx.compose.ui.graphics.Color(it) }
                        ?.copy(alpha = if (runStyle.dim) 0.6f else 1f)
                        ?: androidx.compose.ui.graphics.Color.Unspecified,
                    background = runStyle.background
                        ?.let { androidx.compose.ui.graphics.Color(it) }
                        ?: androidx.compose.ui.graphics.Color.Unspecified,
                    fontWeight = if (runStyle.bold) {
                        androidx.compose.ui.text.font.FontWeight.Bold
                    } else {
                        null
                    },
                    fontStyle = if (runStyle.italic) {
                        androidx.compose.ui.text.font.FontStyle.Italic
                    } else {
                        null
                    },
                    textDecoration = if (runStyle.underline) {
                        androidx.compose.ui.text.style.TextDecoration.Underline
                    } else {
                        null
                    },
                ),
            )
            builder.append(chars.subList(runStart, runEnd).map { it.first }.joinToString(""))
            builder.pop()
            runStart = runEnd
        }
    }
    return builder.toAnnotatedString()
}
