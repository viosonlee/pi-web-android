package org.viosonlee.piweb.api

import okhttp3.WebSocket
import org.json.JSONArray
import org.json.JSONObject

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
    private val machineId: String = client.defaultMachineId,
) {
    private var cachedRevision: String? = null

    private fun basePath(): String = machineTerminalPath(machineId, PLUGIN_ID, projectId, workspaceId)

    /** manifest から Terminal プラグインの backendRevision を取得する。 */
    suspend fun revision(): String {
        cachedRevision?.let { return it }
        val prefix = if (machineId == LOCAL_MACHINE_ID) "" else "${machineApiPath(machineId)}/"
        val manifest = JSONObject(client.rawRequest("GET", "${prefix}pi-web-plugins/manifest.json"))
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

    internal fun refreshRevisionOnNextAttach() { cachedRevision = null }

    private suspend fun request(operation: String, input: Any?): String {
        val body = JSONObject()
            .put("revision", revision())
            .put("input", input ?: JSONObject.NULL)
        return client.rawRequest("POST", "${basePath()}/$operation", jsonBody = body, oneShot = operation == "terminal.run")
    }

    suspend fun list(): List<TerminalInfo> {
        val array = JSONArray(request("terminal.list", null))
        return List(array.length()) { i -> parseTerminalInfo(array.getJSONObject(i)) }
    }

    internal suspend fun runTask(input: JSONObject) = JSONObject(request("terminal.run", input))

    internal suspend fun listRuns(filter: JSONObject): JSONArray =
        JSONArray(request("terminal.list-runs", filter))

    suspend fun create(cols: Int = 100, rows: Int = 40): TerminalInfo {
        val input = JSONObject().put("cols", cols).put("rows", rows)
        return parseTerminalInfo(JSONObject(request("terminal.create", input)))
    }

    suspend fun close(terminalId: String) {
        val result = request("terminal.close", JSONObject().put("terminalId", terminalId))
        check(JSONObject(result).optBoolean("closed")) { "服务器未确认关闭终端" }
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
        onOutput: (String) -> Unit = {},
        onExit: (Int?) -> Unit,
        onError: (String) -> Unit,
        onClosed: (String) -> Unit,
        onReady: () -> Unit = {},
        onCloseDetails: ((WebSocketClosure) -> Unit)? = null,
        onOutputFrame: ((TerminalOutputFrame) -> Unit)? = null,
    ): TerminalConnection {
        val revision = revision()
        val connection = TerminalConnection(onOutput, onExit, onError, onClosed, onReady, TerminalGeometry(cols, rows), onCloseDetails, onOutputFrame)
        val socket = client.openWebSocket(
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

/** Output frames keep the server's replay boundary intact for the VT renderer. */
sealed interface TerminalOutputFrame {
    val data: String
    data class Live(override val data: String) : TerminalOutputFrame
    data class Replay(override val data: String, val complete: Boolean) : TerminalOutputFrame
}

private fun parseTerminalOutputFrame(frame: JSONObject): TerminalOutputFrame? {
    val data = frame.opt("data") as? String ?: return null
    return when (frame.opt("replay")) {
        true -> (frame.opt("replayComplete") as? Boolean)?.let { TerminalOutputFrame.Replay(data, it) }
        false, null -> if (frame.has("replayComplete")) null else TerminalOutputFrame.Live(data)
        else -> null
    }
}

/** attach 済みチャネルの送信側。入力・resize・切断を提供する。 */
class TerminalConnection internal constructor(
    private val onOutput: (String) -> Unit,
    private val onExit: (Int?) -> Unit,
    private val onError: (String) -> Unit,
    private val onClosed: (String) -> Unit,
    private val onReady: () -> Unit = {},
    initialGeometry: TerminalGeometry? = null,
    private val onCloseDetails: ((WebSocketClosure) -> Unit)? = null,
    private val onOutputFrame: ((TerminalOutputFrame) -> Unit)? = null,
) {
    private var socket: WebSocket? = null
    private var ready = false
    private var closed = false
    private val pending = mutableListOf<String>()
    private var pendingResize: TerminalGeometry? = null
    private var sentGeometry = initialGeometry
    private val lock = Any()

    internal fun bind(socket: WebSocket) {
        val accepted = synchronized(lock) {
            if (closed) false else {
                this.socket = socket
                true
            }
        }
        if (!accepted) socket.close(1000, "client close")
    }

    val isReady: Boolean get() = synchronized(lock) { ready && !closed }

    fun sendInput(data: String): Boolean {
        if (data.isEmpty()) return false
        // Each UTF-16 unit takes at most six JSON bytes (a Unicode escape).
        // Leave space for both the input object and the outer channel envelope.
        val chunkSize = (64 * 1024 - 128) / 6
        var start = 0
        while (start < data.length) {
            var end = minOf(start + chunkSize, data.length)
            if (end < data.length && data[end - 1].isHighSurrogate()) end--
            val chunk = data.substring(start, end)
            if (!sendData(JSONObject().put("type", "input").put("data", chunk))) return false
            start = end
        }
        return true
    }

    fun sendResize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        synchronized(lock) {
            if (closed) return
            val geometry = TerminalGeometry(cols, rows)
            if (ready) sendResizeIfChanged(geometry)
            else pendingResize = geometry
        }
    }

    // 呼び出し側は lock を保持する。
    private fun sendResizeIfChanged(geometry: TerminalGeometry) {
        if (geometry == sentGeometry) return
        val data = JSONObject().put("type", "resize").put("cols", geometry.cols).put("rows", geometry.rows)
        if (socket?.send(dataFrame(data)) == true) sentGeometry = geometry
    }

    private fun dataFrame(data: JSONObject) =
        JSONObject().put("version", 1).put("kind", "data").put("data", data).toString()

    fun close() {
        val previousSocket = synchronized(lock) {
            closed = true
            ready = false
            pending.clear()
            pendingResize = null
            socket.also { socket = null }
        }
        previousSocket?.close(1000, "client close")
    }

    private fun sendData(data: JSONObject): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        val frame = dataFrame(data)
        if (!ready) {
            pending += frame
            return@synchronized true
        }
        socket?.send(frame) == true
    }

    internal fun handleMessage(text: String) {
        val envelope = runCatching { JSONObject(text) }.getOrNull() ?: return
        synchronized(lock) {
            if (closed) return
            when (envelope.optString("kind")) {
                "ready" -> {
                    if (ready) return
                    ready = true
                    pendingResize?.let(::sendResizeIfChanged)
                    pendingResize = null
                    pending.forEach { socket?.send(it) }
                    pending.clear()
                    onReady()
                }
                "error" -> onError(
                    listOf(envelope.optString("code"), envelope.optString("message"))
                        .filter { it.isNotBlank() }.joinToString(": "),
                )
                "data" -> {
                    val frame = envelope.optJSONObject("data") ?: return
                    when (frame.optString("type")) {
                        "output" -> parseTerminalOutputFrame(frame)?.let { output ->
                            if (onOutputFrame != null) onOutputFrame.invoke(output) else onOutput(output.data)
                        }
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
    }

    internal fun handleClosed(reason: String) = handleClosed(WebSocketClosure(reason))

    internal fun handleClosed(event: WebSocketClosure) {
        synchronized(lock) {
            if (closed) return
            closed = true
            ready = false
            pending.clear()
            pendingResize = null
            socket = null
            onClosed(event.reason)
            onCloseDetails?.invoke(event)
        }
    }
}
