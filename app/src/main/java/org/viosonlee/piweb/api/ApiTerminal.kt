package org.viosonlee.piweb.api

import okhttp3.WebSocket
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * ターミナル（必須プラグイン pi-web.terminal）のクライアント。
 *
 * 上流プロトコル（pi-web-plugins/terminal/terminalProtocol.ts と
 * src/shared/pluginBackendProtocol.ts、src/client/src/api/pluginBackends.ts）:
 * - backendRevision は GET pi-web-plugins/manifest.json の
 *   id="pi-web.terminal" エントリから取得する。
 * - 一覧/作成/終了/継続は paired plugin backend への POST:
 *   api/paired-plugin-backends/pi-web.terminal/projects/{projectId}/workspaces/{workspaceId}/{operation}
 *   本体は {revision, input}、応答は素の JSON 値。
 *   operation は terminal.list / terminal.create / terminal.close / terminal.continue。
 * - 接続は WebSocket .../channels/terminal.attach。接続直後に
 *   {version:1, kind:"open", revision, input:{terminalId, cols, rows}} を送り、
 *   {kind:"ready"} を待ってから {kind:"data", data:{type:"input"|"resize", ...}} を送る。
 *   サーバーからは {kind:"data", data:{type:"output"|"exit"|"error", ...}} が届く。
 */
data class TerminalInfo(
    val id: String,
    val cwd: String,
    val name: String,
    val createdAt: String,
    val exited: Boolean,
    val exitCode: Int?,
)

class TerminalApi(
    private val client: PiWebClient,
    private val projectId: String,
    private val workspaceId: String,
    private val machineId: String = "local",
) {
    private var cachedRevision: String? = null

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun basePath(): String {
        val prefix = if (machineId == "local") "api" else "api/machines/${enc(machineId)}"
        return "$prefix/paired-plugin-backends/$PLUGIN_ID/projects/${enc(projectId)}/workspaces/${enc(workspaceId)}"
    }

    /** manifest から Terminal プラグインの backendRevision を取得する。 */
    suspend fun revision(): String {
        cachedRevision?.let { return it }
        val manifest = JSONObject(client.rawRequest("GET", "pi-web-plugins/manifest.json"))
        val plugins = manifest.optJSONArray("plugins") ?: JSONArray()
        for (i in 0 until plugins.length()) {
            val entry = plugins.optJSONObject(i) ?: continue
            if (entry.optString("id") == PLUGIN_ID) {
                val revision = entry.optString("backendRevision")
                if (revision.isNotBlank()) {
                    cachedRevision = revision
                    return revision
                }
            }
        }
        throw PiWebException("manifest 中没有 Terminal 插件（可能是 recovery mode）")
    }

    private suspend fun request(operation: String, input: Any?): String {
        val body = JSONObject()
            .put("revision", revision())
            .put("input", input ?: JSONObject.NULL)
        return client.rawRequest("POST", "${basePath()}/$operation", jsonBody = body)
    }

    suspend fun list(): List<TerminalInfo> {
        val array = JSONArray(request("terminal.list", null))
        return List(array.length()) { i -> parseTerminalInfo(array.getJSONObject(i)) }
    }

    suspend fun create(cols: Int = 100, rows: Int = 40): TerminalInfo {
        val input = JSONObject().put("cols", cols).put("rows", rows)
        return parseTerminalInfo(JSONObject(request("terminal.create", input)))
    }

    suspend fun close(terminalId: String) {
        request("terminal.close", JSONObject().put("terminalId", terminalId))
    }

    /** 終了済みターミナルを同じ cwd で再開する。 */
    suspend fun continueTerminal(terminalId: String): TerminalInfo {
        val input = JSONObject().put("terminalId", terminalId)
        return parseTerminalInfo(JSONObject(request("terminal.continue", input)))
    }

    /**
     * ターミナルへ WebSocket 接続する。ready 前の送信は内部で保留し、
     * ready 受信後にまとめて送る。出力は replay 分も含めて onOutput に届く。
     */
    suspend fun attach(
        terminalId: String,
        cols: Int = 100,
        rows: Int = 40,
        onOutput: (String) -> Unit,
        onExit: (Int?) -> Unit,
        onError: (String) -> Unit,
        onClosed: (String) -> Unit,
        onReady: () -> Unit = {},
    ): TerminalConnection {
        val revision = revision()
        val connection = TerminalConnection(onOutput, onExit, onError, onClosed, onReady)
        val socket = client.newWebSocket(
            path = "${basePath()}/channels/terminal.attach",
            onMessage = { text -> connection.handleMessage(text) },
            onClosed = { reason -> connection.handleClosed(reason) },
        )
        connection.bind(socket)
        // OkHttp は接続確立前の send をキューするので open フレームを即送れる。
        val open = JSONObject()
            .put("version", 1)
            .put("kind", "open")
            .put("revision", revision)
            .put(
                "input",
                JSONObject().put("terminalId", terminalId).put("cols", cols).put("rows", rows),
            )
        socket.send(open.toString())
        return connection
    }

    companion object {
        const val PLUGIN_ID = "pi-web.terminal"

        fun parseTerminalInfo(o: JSONObject): TerminalInfo = TerminalInfo(
            id = o.getString("id"),
            cwd = o.optString("cwd"),
            name = o.optString("name"),
            createdAt = o.optString("createdAt"),
            exited = o.optBoolean("exited"),
            exitCode = if (o.has("exitCode") && !o.isNull("exitCode")) o.optInt("exitCode") else null,
        )
    }
}

/** attach 済みチャネルの送信側。入力・resize・切断を提供する。 */
class TerminalConnection internal constructor(
    private val onOutput: (String) -> Unit,
    private val onExit: (Int?) -> Unit,
    private val onError: (String) -> Unit,
    private val onClosed: (String) -> Unit,
    private val onReady: () -> Unit = {},
) {
    private var socket: WebSocket? = null
    private var ready = false
    private var closed = false
    private val pending = mutableListOf<String>()

    internal fun bind(socket: WebSocket) {
        this.socket = socket
    }

    val isReady: Boolean get() = ready && !closed

    fun sendInput(data: String): Boolean {
        if (data.isEmpty() || closed) return false
        // チャネル上限 64KiB/フレームのため分割する（上流 terminalInputFrames 相当）。
        var rest = data
        while (rest.isNotEmpty()) {
            var cut = minOf(16_384, rest.length)
            if (cut < rest.length && rest[cut - 1].isHighSurrogate()) cut -= 1
            val chunk = rest.take(cut)
            rest = rest.drop(cut)
            if (!sendData(JSONObject().put("type", "input").put("data", chunk))) return false
        }
        return true
    }

    fun sendResize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        sendData(JSONObject().put("type", "resize").put("cols", cols).put("rows", rows))
    }

    fun close() {
        closed = true
        socket?.close(1000, "client close")
    }

    private fun sendData(data: JSONObject): Boolean {
        if (closed) return false
        val frame = JSONObject().put("version", 1).put("kind", "data").put("data", data).toString()
        synchronized(pending) {
            if (!ready) {
                pending += frame
                return true
            }
        }
        return socket?.send(frame) == true
    }

    internal fun handleMessage(text: String) {
        val envelope = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (envelope.optString("kind")) {
            "ready" -> {
                val queued: List<String>
                synchronized(pending) {
                    ready = true
                    queued = pending.toList()
                    pending.clear()
                }
                queued.forEach { socket?.send(it) }
                onReady()
            }
            "error" -> onError(
                listOf(envelope.optString("code"), envelope.optString("message"))
                    .filter { it.isNotBlank() }.joinToString(": "),
            )
            "data" -> {
                val frame = envelope.optJSONObject("data") ?: return
                when (frame.optString("type")) {
                    "output" -> onOutput(frame.optString("data"))
                    "exit" -> onExit(
                        if (frame.has("exitCode") && !frame.isNull("exitCode")) {
                            frame.optInt("exitCode")
                        } else {
                            null
                        },
                    )
                    "error" -> onError(frame.optString("message"))
                }
            }
        }
    }

    internal fun handleClosed(reason: String) {
        if (!closed) {
            closed = true
            onClosed(reason)
        }
    }
}
