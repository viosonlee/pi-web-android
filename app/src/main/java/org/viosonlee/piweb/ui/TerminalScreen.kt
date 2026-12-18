package org.viosonlee.piweb.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.TerminalApi
import org.viosonlee.piweb.api.TerminalConnection
import org.viosonlee.piweb.api.TerminalInfo

private const val MAX_OUTPUT_CHARS = 200_000

// ANSI エスケープ（CSI / OSC / 単独 ESC）を除去する。
private val ANSI_REGEX = Regex(
    "\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|\u001B[@-Z\\\\-_]",
)

private fun stripAnsi(text: String): String =
    ANSI_REGEX.replace(text, "").replace("\r\n", "\n").replace('\r', '\n')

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
    var attachKey by remember { mutableStateOf(0) }
    var cols by remember { mutableStateOf(100) }
    val rows = 40
    val scrollState = rememberScrollState()

    suspend fun refreshList() {
        runCatching { api.list() }
            .onSuccess { list ->
                terminals.clear()
                terminals += list
                if (selectedId == null) selectedId = list.firstOrNull { !it.exited }?.id
                    ?: list.firstOrNull()?.id
            }
            .onFailure { error = it.message }
    }

    LaunchedEffect(api) { refreshList() }

    // 選択中ターミナルへ接続する。切替・再接続時は張り替える。
    DisposableEffect(api, selectedId, attachKey) {
        val terminalId = selectedId
        var conn: TerminalConnection? = null
        if (terminalId != null) {
            output = ""
            status = "连接中…"
            val job = scope.launch {
                runCatching {
                    api.attach(
                        terminalId = terminalId,
                        cols = cols,
                        rows = rows,
                        onOutput = { chunk ->
                            scope.launch {
                                output = (output + chunk).takeLast(MAX_OUTPUT_CHARS)
                            }
                        },
                        onExit = { code ->
                            scope.launch {
                                status = "已结束" + (code?.let { " (exit $it)" } ?: "")
                                refreshList()
                            }
                        },
                        onError = { message -> scope.launch { error = message } },
                        onClosed = { reason ->
                            scope.launch { status = "连接断开：$reason" }
                        },
                    )
                }.onSuccess {
                    conn = it
                    connection = it
                    status = "已连接"
                }.onFailure { error = it.message }
            }
            onDispose {
                job.cancel()
                conn?.close()
                if (connection === conn) connection = null
            }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(output) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text("终端", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(workspacePath, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            Button(onClick = {
                scope.launch {
                    runCatching { api.create(cols, rows) }
                        .onSuccess { created ->
                            refreshList()
                            selectedId = created.id
                        }
                        .onFailure { error = it.message }
                }
            }) { Text("新建") }
        }

        if (terminals.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                terminals.forEach { terminal ->
                    val label = terminal.name.ifBlank { terminal.id.take(8) } +
                        if (terminal.exited) "（已结束）" else ""
                    if (terminal.id == selectedId) {
                        Button(onClick = { }) { Text(label, fontSize = 12.sp) }
                    } else {
                        OutlinedButton(onClick = { selectedId = terminal.id }) {
                            Text(label, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        status?.let { Text(it, fontSize = 12.sp) }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 等幅 12sp の概算文字幅から cols を求め、変化したら resize を送る。
            val estimatedCols = (maxWidth.value / 7.2f).toInt().coerceIn(40, 240)
            LaunchedEffect(estimatedCols) {
                if (estimatedCols != cols) {
                    cols = estimatedCols
                    connection?.sendResize(estimatedCols, rows)
                }
            }
            Text(
                text = if (output.isBlank()) androidx.compose.ui.text.AnnotatedString("（无输出，点「新建」创建终端）") else ansiAnnotated(output),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxSize().verticalScroll(scrollState).padding(4.dp),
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
                OutlinedButton(onClick = { connection?.sendInput(sequence) }) {
                    Text(label, fontSize = 12.sp)
                }
            }
            OutlinedButton(onClick = { attachKey++ }) { Text("重新连接", fontSize = 12.sp) }
            selectedId?.let { terminalId ->
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { api.close(terminalId) }
                            .onSuccess {
                                if (selectedId == terminalId) selectedId = null
                                output = ""
                                refreshList()
                            }
                            .onFailure { error = it.message }
                    }
                }) { Text("关闭", fontSize = 12.sp) }
            }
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
                enabled = connection != null,
                onClick = {
                    connection?.sendInput(draft + "\r")
                    draft = ""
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

/** SGR 颜色解析为 AnnotatedString，其余 CSI/OSC 剥离，\r 回车覆盖行首。 */
private fun ansiAnnotated(raw: String): androidx.compose.ui.text.AnnotatedString {
    val builder = androidx.compose.ui.text.AnnotatedString.Builder()
    var color: Long? = null
    var bold = false
    var i = 0
    val text = raw.replace("\r\n", "\n")
    while (i < text.length) {
        val c = text[i]
        if (c == '\u001B' && i + 1 < text.length && text[i + 1] == '[') {
            var j = i + 2
            while (j < text.length && text[j] !in '@'..'~') j++
            if (j >= text.length) break
            if (text[j] == 'm') {
                val codes = text.substring(i + 2, j).split(';')
                    .mapNotNull { it.toIntOrNull() }.ifEmpty { listOf(0) }
                for (code in codes) {
                    when {
                        code == 0 -> { color = null; bold = false }
                        code == 1 -> bold = true
                        code == 39 -> color = null
                        code in SGR_COLORS -> color = SGR_COLORS[code]
                    }
                }
            }
            i = j + 1
        } else if (c == '\u001B') {
            i += 2
        } else if (c == '\r') {
            builder.append("\n")
            i++
        } else {
            val style = androidx.compose.ui.text.SpanStyle(
                color = color?.let { androidx.compose.ui.graphics.Color(it) }
                    ?: androidx.compose.ui.graphics.Color.Unspecified,
                fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.Bold else null,
            )
            builder.pushStyle(style)
            builder.append(c)
            builder.pop()
            i++
        }
    }
    return builder.toAnnotatedString()
}
