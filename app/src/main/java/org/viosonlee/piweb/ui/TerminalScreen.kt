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
            status = "接続中…"
            val job = scope.launch {
                runCatching {
                    api.attach(
                        terminalId = terminalId,
                        cols = cols,
                        rows = rows,
                        onOutput = { chunk ->
                            scope.launch {
                                output = (output + stripAnsi(chunk)).takeLast(MAX_OUTPUT_CHARS)
                            }
                        },
                        onExit = { code ->
                            scope.launch {
                                status = "終了しました" + (code?.let { " (exit $it)" } ?: "")
                                refreshList()
                            }
                        },
                        onError = { message -> scope.launch { error = message } },
                        onClosed = { reason ->
                            scope.launch { status = "切断: $reason" }
                        },
                    )
                }.onSuccess {
                    conn = it
                    connection = it
                    status = "接続済み"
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
            TextButton(onClick = onBack) { Text("← 戻る") }
            Column(modifier = Modifier.weight(1f)) {
                Text("ターミナル", fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
            }) { Text("新規") }
        }

        if (terminals.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                terminals.forEach { terminal ->
                    val label = terminal.name.ifBlank { terminal.id.take(8) } +
                        if (terminal.exited) " (終了)" else ""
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
                text = output.ifBlank { "（出力なし。「新規」でターミナルを作成）" },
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
            OutlinedButton(onClick = { attachKey++ }) { Text("再接続", fontSize = 12.sp) }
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
                }) { Text("閉じる", fontSize = 12.sp) }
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
                label = { Text("コマンド") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(
                enabled = connection != null,
                onClick = {
                    connection?.sendInput(draft + "\r")
                    draft = ""
                },
            ) { Text("送信") }
        }
    }
}
