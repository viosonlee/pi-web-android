package org.viosonlee.piweb.api

import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

data class WebSocketClosure(val reason: String, val code: Int? = null, val httpStatus: Int? = null) {
    val wasClean: Boolean get() = code == 1000
    val requiresAuthentication: Boolean get() = httpStatus == 401 || httpStatus == 403
}

/**
 * Native client for the pi-web Web/API (jmfederico/pi-web, baseline 1.202612.4).
 *
 * Contract extracted from upstream src/client/src/api/{clients,urls,sockets}.ts
 * and src/shared/apiTypes.ts. All paths are machine-scoped:
 * api/machines/{machineId}/... with machineId "local" for the gateway itself.
 */
class PiWebClient private constructor(
    private val profile: ServerProfile,
    val defaultMachineId: String,
    private val http: OkHttpClient,
) {
    constructor(profile: ServerProfile) : this(profile, LOCAL_MACHINE_ID, buildHttp(profile))

    /** リモートマシンも同じゲートウェイと接続プール、Cookie を使う。 */
    fun forMachine(machineId: String): PiWebClient =
        if (machineId == defaultMachineId) this else PiWebClient(profile, machineId, http)

    private val base: String = profile.baseUrl.trimEnd('/')
    internal val projectOrderScope: String get() = JSONArray(listOf(base, defaultMachineId)).toString()

    internal fun sessionBrowserLink(session: CatalogSession): String? =
        if (session.info.archived || session.persisted) sessionBrowserLink(profile.baseUrl, defaultMachineId, session.info.id)
        else null

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun requestBuilder(path: String): Request.Builder {
        val builder = Request.Builder().url("$base/$path")
        if (profile.cookie.isNotBlank()) builder.header("Cookie", profile.cookie)
        return builder
    }

    internal fun newAuthenticatedCall(path: String, method: String, body: RequestBody): Call =
        http.newCall(requestBuilder(path).method(method, body).build())

    internal fun newScopedReadCall(path: String, method: String, body: RequestBody? = null): Call =
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(requestBuilder(path).method(method, body).build())
            .also { it.timeout().timeout(15, java.util.concurrent.TimeUnit.SECONDS) }

    internal fun newWorkspaceUploadCall(path: String, body: RequestBody): Call =
        http.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
            .newCall(requestBuilder(path).put(body).build())

    internal fun newWorkspaceDownloadCall(path: String): Call =
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(requestBuilder(path).get().header("Accept-Encoding", "identity").build())

    internal fun newWorkspaceAudioCall(path: String, start: Long, end: Long): Call =
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(requestBuilder(path).get().header("Accept-Encoding", "identity")
                .header("Range", "bytes=$start-$end").build())
            .also { it.timeout().timeout(15, java.util.concurrent.TimeUnit.SECONDS) }

    /** Raw authenticated request for feature modules; path is relative to the base URL. */
    suspend fun rawRequest(
        method: String,
        path: String,
        jsonBody: JSONObject? = null,
        textBody: String? = null,
        oneShot: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val builder = requestBuilder(path)
        when {
            jsonBody != null -> {
                val payload = jsonBody.toString().toRequestBody(JSON_MEDIA)
                builder.method(method, if (!oneShot) payload else object : RequestBody() {
                    override fun contentType() = payload.contentType()
                    override fun contentLength() = payload.contentLength()
                    override fun isOneShot() = true
                    override fun writeTo(sink: okio.BufferedSink) = payload.writeTo(sink)
                })
            }
            textBody != null -> builder.method(
                method,
                textBody.toRequestBody("text/plain; charset=utf-8".toMediaType()),
            )
            method == "GET" -> builder.get()
            method == "DELETE" -> builder.delete()
            else -> builder.method(method, ByteArray(0).toRequestBody(null))
        }
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(builder.build())
            // Cancellation must interrupt optional catalog reads, not wait for the socket timeout.
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            checkResponse(it)
                            it.body?.string() ?: "{}"
                        }
                    }
                    if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    /**
     * 認証付き GET で生バイト列を取得する（ファイルプレビュー用）。
     * 上限を超えたら読み切りを待たずに打ち切って例外にする。
     */
    suspend fun rawBytes(path: String, maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(path).get().build()).execute().use { response ->
            checkResponse(response)
            val body = response.body ?: throw PiWebException("空响应")
            if (body.contentLength() > maxBytes) {
                throw PiWebException("文件过大（超过 ${maxBytes / (1024 * 1024)}MB），无法预览")
            }
            body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw PiWebException("文件过大（超过 ${maxBytes / (1024 * 1024)}MB），无法预览")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    fun wsUrl(path: String): String =
        base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/" + path

    fun cookieHeader(): String = profile.cookie

    suspend fun sessionImage(
        session: SessionInfo,
        media: SessionImage.Reference,
        machineId: String = defaultMachineId,
    ): ByteArray = rawBytes(sessionImagePath(session, media, machineId), MAX_SESSION_IMAGE_BYTES)

    fun newWebSocket(
        path: String,
        onMessage: (String) -> Unit,
        onClosed: (String) -> Unit,
        onOpen: () -> Unit = {},
    ): WebSocket = openWebSocket(path, onMessage, { onClosed(it.reason) }, onOpen)

    internal fun openWebSocket(
        path: String,
        onMessage: (String) -> Unit,
        onClosed: (WebSocketClosure) -> Unit,
        onOpen: () -> Unit = {},
    ): WebSocket {
        val request = Request.Builder().url(wsUrl(path)).apply {
            if (profile.cookie.isNotBlank()) header("Cookie", profile.cookie)
        }.build()
        return http.newWebSocket(request, object : WebSocketListener() {
            private val closed = AtomicBoolean()

            private fun finish(event: WebSocketClosure) {
                if (closed.compareAndSet(false, true)) onClosed(event)
            }

            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen()

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!closed.get()) onMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                finish(WebSocketClosure(t.message ?: "WebSocket 错误", httpStatus = response?.code))

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish(WebSocketClosure(reason.ifBlank { "连接已关闭 ($code)" }, code = code))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                finish(WebSocketClosure(reason.ifBlank { "连接已关闭 ($code)" }, code = code))
        })
    }

    private suspend fun getJson(path: String): String = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(path).get().build()).execute().use { response ->
            checkResponse(response)
            response.body?.string() ?: throw PiWebException("空响应")
        }
    }

    private suspend fun postJson(path: String, body: JSONObject): String = withContext(Dispatchers.IO) {
        val request = requestBuilder(path)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(request).execute().use { response ->
            checkResponse(response)
            response.body?.string() ?: "{}"
        }
    }

    private fun checkResponse(response: Response) {
        if (response.isSuccessful) return
        val detail = runCatching { response.body?.string() }.getOrNull().orEmpty()
        throw PiWebException(
            when (response.code) {
                401, 403 -> "认证错误 (${response.code})，请检查 Cookie"
                else -> "HTTP ${response.code}: ${detail.take(200)}"
            },
        )
    }

    suspend fun projects(machineId: String = defaultMachineId): List<Project> {
        val array = JSONArray(getJson("${machineApiPath(machineId)}/projects"))
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Project(o.getString("id"), o.optString("name"), o.optString("path"))
        }
    }

    suspend fun workspaces(
        projectId: String, machineId: String = defaultMachineId, requireIdentity: Boolean = false,
    ): List<Workspace> {
        val root = JSONObject(getJson("${machineProjectPath(machineId, projectId)}/workspaces"))
        val array = root.optJSONArray("workspaces") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val id = (o.opt("id") as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            if (requireIdentity && (o.opt("projectId") != projectId || o.opt("isMain") !is Boolean ||
                    o.opt("path") !is String || o.opt("id") !is String)) return@mapNotNull null
            Workspace(
                id = id,
                projectId = o.optString("projectId", projectId),
                path = o.optString("path"),
                label = o.optString("label"),
                isMain = o.optBoolean("isMain"),
                removal = parseWorkspaceRemovalOffer(o, machineId, projectId),
                attachmentsFolder = o.optJSONObject("effectiveConfig")?.optJSONObject("attachments")?.opt("defaultFolder") as? String,
                uploadsFolder = uploadFolderPreference(o.optJSONObject("effectiveConfig")),
                provider = parseWorkspaceProviderIdentity(o),
                infoIdentityVerified = hasVerifiedWorkspaceInfoIdentity(o, projectId),
                routeIdentityVerified = hasVerifiedWorkspaceRouteIdentity(o, projectId),
            )
        }
    }

    suspend fun sessions(cwd: String, machineId: String = defaultMachineId): List<SessionInfo> {
        val array = JSONArray(getJson("${machineApiPath(machineId)}/sessions?cwd=${enc(cwd)}"))
        return List(array.length()) { i -> parseSessionInfo(array.getJSONObject(i)) }
            .sortedByDescending { it.modified }
    }

    suspend fun startSession(cwd: String, machineId: String = defaultMachineId): SessionInfo {
        val body = JSONObject().put("cwd", cwd)
        return parseSessionInfo(JSONObject(postJson("${machineApiPath(machineId)}/sessions", body)))
    }

    internal suspend fun transcriptSnapshot(
        session: SessionInfo,
        limit: Int = 100,
        machineId: String = defaultMachineId,
    ): TranscriptSnapshot {
        val path = "${machineSessionPath(machineId, session.id)}/transcript-snapshot" +
            "?cwd=${enc(session.cwd)}&limit=$limit&media=reference"
        val root = JSONObject(getJson(path))
        val page = root.getJSONObject("page")
        val messagesArray = page.optJSONArray("messages") ?: JSONArray()
        val partial = root.optJSONObject("partial")?.let { parseMessage(it) }
        return TranscriptSnapshot(
            page = parseTranscriptHistoryPage(page),
            status = parseStatus(root.optJSONObject("status")),
            seq = root.optLong("seq", 0),
            partial = partial,
            ask = pendingTranscriptAsk(messagesArray),
        )
    }

    internal suspend fun earlierTranscript(
        session: SessionInfo,
        before: Int? = null,
        limit: Int = 100,
    ): TranscriptHistoryPage {
        require((before == null || before > 0) && limit > 0)
        val cwd = if (session.cwd.isBlank()) "" else "cwd=${enc(session.cwd)}&"
        val path = "${machineSessionPath(defaultMachineId, session.id)}/messages" +
            "?${cwd}limit=$limit" + (before?.let { "&before=$it" } ?: "") + "&media=reference"
        return suspendCancellableCoroutine { continuation ->
            val call = newScopedReadCall(path, "GET")
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val parsed = runCatching {
                        response.use {
                            checkResponse(it)
                            val text = it.body?.string() ?: throw PiWebException("空响应")
                            parseTranscriptHistoryPage(JSONObject(text), requireCursor = true)
                        }
                    }
                    if (continuation.isActive) parsed.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    suspend fun prompt(
        session: SessionInfo,
        text: String,
        machineId: String = defaultMachineId,
        attachments: org.json.JSONArray? = null,
        streamingBehavior: String? = null,
    ) {
        val body = JSONObject().put("cwd", session.cwd).put("text", text)
        if (streamingBehavior != null) {
            require(streamingBehavior == "steer" || streamingBehavior == "followUp")
            body.put("streamingBehavior", streamingBehavior)
        }
        if (attachments != null && attachments.length() > 0) body.put("attachments", attachments)
        rawRequest("POST", "${machineSessionPath(machineId, session.id)}/prompt", body, oneShot = true)
    }

    /**
     * 添付をワークスペースへ保存する（上流 saveAttachments）。
     * 戻り値の path をプロンプト本文に @path 形式で参照して送るのが上流の流儀。
     */
    suspend fun saveAttachments(
        session: SessionInfo,
        attachments: JSONArray,
        machineId: String = defaultMachineId,
        folder: String? = null,
    ): List<SavedAttachment> {
        val body = JSONObject().put("cwd", session.cwd).put("attachments", attachments)
        val root = JSONObject(
            rawRequest("POST", "${machineSessionPath(machineId, session.id)}/attachments", body.put("folder", folder), oneShot = true),
        )
        val array = root.optJSONArray("attachments") ?: JSONArray()
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            SavedAttachment(o.getString("path"), o.optString("mimeType"), o.optLong("size"))
        }
    }

    suspend fun abort(session: SessionInfo, machineId: String = defaultMachineId) {
        val body = JSONObject().put("cwd", session.cwd)
        postJson("${machineSessionPath(machineId, session.id)}/abort", body)
    }

    /**
     * Opens the per-session event WebSocket. Events are SessionUiEvent JSON
     * objects with a monotonic per-session `seq` watermark.
     */
    fun sessionEvents(
        session: SessionInfo,
        machineId: String = defaultMachineId,
        onEvent: (JSONObject) -> Unit,
        onClosed: (String) -> Unit,
        onOpen: () -> Unit = {},
    ): WebSocket {
        return newWebSocket(
            path = "${machineSessionPath(machineId, session.id)}/events" +
                "?cwd=${enc(session.cwd)}&media=reference",
            onOpen = onOpen,
            onMessage = { text -> runCatching { JSONObject(text) }.getOrNull()?.let(onEvent) },
            onClosed = onClosed,
        )
    }

    companion object {
        private fun buildHttp(profile: ServerProfile): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            // 跨主机重定向不得携带认证 Cookie：逐跳校验 origin。
            .followRedirects(false)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val baseHost = okhttp3.HttpUrl.Companion.run {
                    profile.baseUrl.toHttpUrlOrNull()?.host
                }
                val cleaned = if (baseHost == null || request.url.host != baseHost) {
                    request.newBuilder().removeHeader("Cookie").build()
                } else request
                chain.proceed(cleaned)
            }
            .build()

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun parseSessionInfo(o: JSONObject): SessionInfo = SessionInfo(
            id = o.getString("id"),
            cwd = o.optString("cwd"),
            name = o.optString("name").ifBlank { null },
            created = o.optString("created"),
            modified = o.optString("modified"),
            messageCount = o.optInt("messageCount"),
            firstMessage = o.optString("firstMessage"),
            archived = o.optBoolean("archived"),
            path = o.optString("path"),
            parentSessionPath = (o.opt("parentSessionPath") as? String)?.takeIf(String::isNotBlank),
            agentSubsession = o.opt("agentSubsession") == true,
        )

        fun parseStatus(o: JSONObject?): SessionStatus {
            if (o == null) return SessionStatus(false, false, null, null)
            val model = o.optJSONObject("model")
            val modelLabel = model?.let {
                listOf(it.optString("provider"), it.optString("id"))
                    .filter { part -> part.isNotBlank() }
                    .joinToString("/")
                    .ifBlank { null }
            }
            return SessionStatus(
                isStreaming = o.optBoolean("isStreaming"),
                isCompacting = o.optBoolean("isCompacting"),
                modelLabel = modelLabel,
                thinkingLevel = o.optString("thinkingLevel").ifBlank { null },
                pendingDialogs = parsePendingDialogs(o),
                isBashRunning = o.optBoolean("isBashRunning"),
                pendingMessageCount = o.optInt("pendingMessageCount"),
                queue = o.optJSONArray("queuedMessages")?.let { rows ->
                    List(rows.length()) { parseQueuedMessage(rows.getJSONObject(it)) }
                }.orEmpty(),
                warnings = o.optJSONArray("warnings")?.let { rows ->
                    (0 until rows.length()).mapNotNull { index ->
                        val w = rows.optJSONObject(index) ?: return@mapNotNull null
                        val text = w.opt("message") as? String ?: return@mapNotNull null
                        SessionWarning(listOfNotNull(text, w.opt("source") as? String, w.opt("path") as? String)
                            .joinToString("\n"), w.optJSONObject("dismiss")?.opt("id") as? String)
                    }
                }.orEmpty(),
            )
        }

        internal fun isVisible(raw: JSONObject): Boolean =
            raw.optString("role") != "custom" || raw.optBoolean("display", true)

        /** Parses a Pi AgentMessage: {role, content: string | parts[]}. */
        fun parseMessage(o: JSONObject): ChatMessage {
            val role = o.optString("role", "unknown")
            privateRequest(o)?.let {
                return ChatMessage("toolResult",listOf(ChatPart(PartKind.TOOL_RESULT, "私密输入")),
                    entryId = o.opt("entryId") as? String, streamId = o.opt("toolCallId") as? String, privateRecord = it)
            }
            if (role == "bashExecution") return shellFinish(shellStart(o),o)
            val parts = mutableListOf<ChatPart>()
            val type = if (role == "custom") o.optString("customType").ifBlank { null } else null
            val details = o.optJSONObject("details")
            val sender = if (type == "session.message" && o.opt("content") is String && details?.opt("body") is String)
                details.optString("sendingSessionId").ifBlank { null } else null
            val label = if (sender != null) "来自会话 · $sender" else type?.let { "插件 · $it" }
            when (val content = if (sender != null) details?.opt("body") else o.opt("content")) {
                is String -> if (content.isNotBlank()) {
                    parts += ChatPart(
                        if (role == "toolResult") PartKind.TOOL_RESULT else PartKind.TEXT,
                        content,
                        o.optString("toolName").ifBlank { null },
                    )
                }
                is JSONArray -> for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    when (part.optString("type")) {
                        "text" -> part.optString("text").takeIf { it.isNotBlank() }?.let {
                            parts += ChatPart(
                                if (role == "toolResult") PartKind.TOOL_RESULT else PartKind.TEXT,
                                it,
                                o.optString("toolName").ifBlank { null },
                            )
                        }
                        "thinking" -> part.optString("thinking").takeIf { it.isNotBlank() }?.let {
                            parts += ChatPart(PartKind.THINKING, it)
                        }
                        "toolCall" -> parts += ChatPart(
                            PartKind.TOOL_CALL,
                            part.optJSONObject("arguments")?.toString(2) ?: "",
                            part.optString("name").ifBlank { null },
                        )
                        "image" -> parts += ChatPart(
                            PartKind.IMAGE,
                            "[图片]",
                            image = SessionImage.from(
                                part.optString("mediaId"),
                                part.optString("data"),
                                part.optLong("byteSize", 0L),
                            ),
                        )
                        else -> Unit
                    }
                }
            }
            return ChatMessage(role, parts, o.optString("entryId").ifBlank { null }, o.optString("streamId").ifBlank { null }, label)
        }
    }
}

class PiWebException(message: String) : Exception(message)
