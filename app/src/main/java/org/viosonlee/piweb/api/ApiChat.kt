package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * チャット拡張 API。pi-web 1.202612.4 の sessionsApi（clients.ts）と
 * apiTypes.ts の型に対応する。パスは api/machines/{machineId}/sessions/{id}/... 形式で、
 * GET は ?cwd= クエリ、POST は body に cwd を含めるのが上流の契約。
 */

// ---------- モデル ----------

/** 選択可能なモデル（SessionModel）。 */
data class ModelInfo(
    val provider: String,
    val id: String,
    val name: String?,
    val contextWindow: Int?,
) {
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: id
    val key: String get() = "$provider/$id"
}

/** スラッシュコマンド（SlashCommand）。 */
data class SlashCommandInfo(
    val name: String,
    val description: String?,
    val argumentHint: String?,
    val source: String,
)

/** コマンド実行結果（CommandResult の判別共用体を平坦化）。 */
data class CommandResultInfo(
    val type: String,
    val message: String?,
    val requestId: String?,
    val title: String?,
    val options: List<CommandOptionInfo>,
    val promptDraft: String?,
    val session: SessionInfo? = null,
    val raw: JSONObject,
    val tree: SessionTreeSnapshot? = null,
)

data class CommandOptionInfo(val value: String, val label: String, val description: String?)

/** キュー済みメッセージ（QueuedSessionMessage）。 */
data class QueuedMessageInfo(
    val kind: String,
    val text: String,
    val hasAttachments: Boolean,
    val attachmentCount: Int,
)

/** ask_user の選択肢（AskUserQuestionOption）。 */
data class AskOptionInfo(val value: String, val label: String, val detail: String?)

/** ask_user の質問（AskUserQuestion）。 */
data class AskQuestionInfo(
    val id: String,
    val question: String,
    val detail: String?,
    val options: List<AskOptionInfo>,
    val multiple: Boolean,
)

/** ask_user の質問セット（AskUserRequest）。 */
data class AskRequestInfo(
    val askId: String,
    val askedAt: String,
    val context: String?,
    val questions: List<AskQuestionInfo>,
)

/** ask_user への回答（AskUserAnswer）。 */
data class AskAnswerInfo(
    val id: String,
    val values: List<String>,
    val otherText: String? = null,
    val comment: String? = null,
)

/** 拡張ダイアログ（PendingExtensionDialog）。kind は confirm / select / input。 */
data class PendingDialogInfo(
    val dialogId: String,
    val kind: String,
    val title: String,
    val message: String?,
    val options: List<String>,
    val placeholder: String?,
    val askedAt: String,
    val timeoutAt: String?,
    val runScoped: Boolean,
)

/** セッション状態の詳細版（SessionStatus）。既存 SessionStatus より項目が多い。 */
data class SessionStatusDetail(
    val sessionId: String,
    val isStreaming: Boolean,
    val isCompacting: Boolean,
    val isBashRunning: Boolean,
    val model: ModelInfo?,
    val thinkingLevel: String?,
    val pendingMessageCount: Int,
    val queuedMessages: List<QueuedMessageInfo>,
    val pendingDialogs: List<PendingDialogInfo>,
    val messageCount: Int?,
    val totalTokens: Long,
    val cost: Double,
    val contextPercent: Double?,
    val suggestedInput: String?,
    val warnings: List<String>,
    val interventionRequired: Boolean = false,
)

// ---------- パス組み立て ----------

private fun encChat(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun sessionBase(session: SessionInfo, machineId: String): String =
    machineSessionPath(machineId, session.id)

private fun sessionQueryPath(session: SessionInfo, endpoint: String, machineId: String): String =
    "${sessionBase(session, machineId)}/$endpoint?cwd=${encChat(session.cwd)}"

private fun sessionBody(session: SessionInfo, fields: JSONObject = JSONObject()): JSONObject =
    JSONObject().put("cwd", session.cwd).also { body ->
        val keys = fields.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            body.put(key, fields.get(key))
        }
    }

private suspend fun PiWebClient.postSession(
    session: SessionInfo,
    endpoint: String,
    machineId: String,
    fields: JSONObject = JSONObject(),
): String = rawRequest("POST", "${sessionBase(session, machineId)}/$endpoint", sessionBody(session, fields))

// ---------- パーサ ----------

fun parseModelInfo(o: JSONObject): ModelInfo = ModelInfo(
    provider = o.optString("provider"),
    id = o.optString("id"),
    name = o.optString("name").ifBlank { null },
    contextWindow = if (o.has("contextWindow") && !o.isNull("contextWindow")) o.optInt("contextWindow") else null,
)

fun parsePendingDialog(o: JSONObject): PendingDialogInfo {
    val optionsArray = o.optJSONArray("options")
    return PendingDialogInfo(
        dialogId = o.optString("dialogId"),
        kind = o.optString("kind"),
        title = o.optString("title"),
        message = o.optString("message").ifBlank { null },
        options = if (optionsArray == null) emptyList()
        else List(optionsArray.length()) { optionsArray.optString(it) },
        placeholder = o.optString("placeholder").ifBlank { null },
        askedAt = o.optString("askedAt"),
        timeoutAt = o.optString("timeoutAt").ifBlank { null },
        runScoped = o.optBoolean("runScoped"),
    )
}

internal fun parsePendingDialogs(o: JSONObject): List<PendingDialogInfo> {
    val dialogs = o.optJSONArray("pendingDialogs") ?: return emptyList()
    return (0 until dialogs.length()).mapNotNull { i ->
        dialogs.optJSONObject(i)?.let(::parsePendingDialog)?.takeIf { it.dialogId.isNotBlank() }
    }.distinctBy { it.dialogId }
}

// 最新スナップショットでは、会話を進めない通知を飛ばして未回答の質問を復元する。
internal fun pendingTranscriptAsk(messages: JSONArray): AskRequestInfo? {
    for (i in messages.length() - 1 downTo 0) {
        val message = messages.optJSONObject(i) ?: continue
        val ask = message.optJSONObject("details")?.optJSONObject("ask")?.let(::parseAskRequest)
        if (ask != null) return ask
        when (message.optString("role")) {
            "user", "assistant", "toolResult" -> return null
            "custom" -> if (message.optString("customType") == "pi-web.ask.answers") return null
        }
    }
    return null
}

fun parseQueuedMessage(o: JSONObject): QueuedMessageInfo = QueuedMessageInfo(
    kind = o.optString("kind"),
    text = o.optString("text"),
    hasAttachments = o.optBoolean("hasAttachments"),
    attachmentCount = o.optInt("attachmentCount"),
)

fun parseSessionStatusDetail(o: JSONObject): SessionStatusDetail {
    val queued = o.optJSONArray("queuedMessages")
    val warnings = o.optJSONArray("warnings")
    return SessionStatusDetail(
        sessionId = o.optString("sessionId"),
        isStreaming = o.optBoolean("isStreaming"),
        interventionRequired = o.optBoolean("interventionRequired"),
        isCompacting = o.optBoolean("isCompacting"),
        isBashRunning = o.optBoolean("isBashRunning"),
        model = o.optJSONObject("model")?.let { parseModelInfo(it) },
        thinkingLevel = o.optString("thinkingLevel").ifBlank { null },
        pendingMessageCount = o.optInt("pendingMessageCount"),
        queuedMessages = if (queued == null) emptyList()
        else List(queued.length()) { parseQueuedMessage(queued.optJSONObject(it) ?: JSONObject()) },
        pendingDialogs = parsePendingDialogs(o),
        messageCount = if (o.has("messageCount") && !o.isNull("messageCount")) o.optInt("messageCount") else null,
        totalTokens = o.optJSONObject("tokens")?.optLong("total") ?: 0L,
        cost = o.optDouble("cost", 0.0),
        contextPercent = o.optJSONObject("contextUsage")
            ?.takeIf { it.has("percent") && !it.isNull("percent") }
            ?.optDouble("percent"),
        suggestedInput = o.optString("suggestedInput").ifBlank { null },
        warnings = if (warnings == null) emptyList()
        else List(warnings.length()) { warnings.optJSONObject(it)?.optString("message") ?: "" }
            .filter { it.isNotBlank() },
    )
}

/** ツール結果 details 等に埋め込まれた AskUserRequest JSON を解析する。不正なら null。 */
fun parseAskRequest(o: JSONObject): AskRequestInfo? {
    val askId = o.optString("askId")
    val questionsArray = o.optJSONArray("questions") ?: return null
    if (askId.isBlank()) return null
    val questions = List(questionsArray.length()) { i ->
        val q = questionsArray.optJSONObject(i) ?: JSONObject()
        val optionsArray = q.optJSONArray("options")
        AskQuestionInfo(
            id = q.optString("id"),
            question = q.optString("question"),
            detail = q.optString("detail").ifBlank { null },
            options = if (optionsArray == null) emptyList()
            else List(optionsArray.length()) { j ->
                val opt = optionsArray.optJSONObject(j) ?: JSONObject()
                AskOptionInfo(
                    value = opt.optString("value"),
                    label = opt.optString("label"),
                    detail = opt.optString("detail").ifBlank { null },
                )
            },
            multiple = q.optBoolean("multiple"),
        )
    }
    return AskRequestInfo(
        askId = askId,
        askedAt = o.optString("askedAt"),
        context = o.optString("context").ifBlank { null },
        questions = questions,
    )
}

private fun parseCommandResult(o: JSONObject): CommandResultInfo {
    val optionsArray = o.optJSONArray("options")
    return CommandResultInfo(
        type = o.optString("type"),
        message = o.optString("message").ifBlank { null },
        requestId = o.optString("requestId").ifBlank { null },
        title = o.optString("title").ifBlank { null },
        options = if (optionsArray == null) emptyList()
        else List(optionsArray.length()) { i ->
            val opt = optionsArray.optJSONObject(i) ?: JSONObject()
            CommandOptionInfo(
                value = opt.optString("value"),
                label = opt.optString("label"),
                description = opt.optString("description").ifBlank { null },
            )
        },
        promptDraft = o.optString("promptDraft").ifBlank { null },
        session = o.optJSONObject("session")?.let { s ->
            SessionInfo(
                id = s.optString("id"),
                cwd = s.optString("cwd"),
                name = s.optString("name").ifBlank { null },
                created = s.optString("created"),
                modified = s.optString("modified"),
                messageCount = s.optInt("messageCount"),
                firstMessage = s.optString("firstMessage"),
                archived = s.optBoolean("archived"),
            ).takeIf { it.id.isNotBlank() }
        },
        raw = o,
        tree = if (o.optString("type") == "tree") parseSessionTree(o.getJSONObject("tree")) else null,
    )
}

// ---------- モデル / 思考レベル ----------

/** 選択可能なモデル一覧（GET models）。 */
suspend fun PiWebClient.chatModels(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): List<ModelInfo> {
    val root = JSONObject(rawRequest("GET", sessionQueryPath(session, "models", machineId)))
    val array = root.optJSONArray("models") ?: JSONArray()
    return List(array.length()) { parseModelInfo(array.optJSONObject(it) ?: JSONObject()) }
}

/** モデル切替（POST model）。切替後の状態を返す。 */
suspend fun PiWebClient.chatSetModel(
    session: SessionInfo,
    provider: String,
    modelId: String,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val fields = JSONObject().put("provider", provider).put("modelId", modelId)
    return parseSessionStatusDetail(JSONObject(postSession(session, "model", machineId, fields)))
}

/** モデル循環切替（POST model/cycle）。direction は forward / backward。 */
suspend fun PiWebClient.chatCycleModel(
    session: SessionInfo,
    direction: String = "forward",
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val fields = JSONObject().put("direction", direction)
    return parseSessionStatusDetail(JSONObject(postSession(session, "model/cycle", machineId, fields)))
}

/** 思考レベル一覧（GET thinking-levels）。 */
suspend fun PiWebClient.chatThinkingLevels(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): List<String> {
    val root = JSONObject(rawRequest("GET", sessionQueryPath(session, "thinking-levels", machineId)))
    val array = root.optJSONArray("levels") ?: JSONArray()
    return List(array.length()) { array.optString(it) }
}

/** 思考レベル切替（POST thinking-level）。 */
suspend fun PiWebClient.chatSetThinkingLevel(
    session: SessionInfo,
    level: String,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val fields = JSONObject().put("level", level)
    return parseSessionStatusDetail(JSONObject(postSession(session, "thinking-level", machineId, fields)))
}

/** 思考レベル循環切替（POST thinking-level/cycle）。 */
suspend fun PiWebClient.chatCycleThinkingLevel(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): SessionStatusDetail =
    parseSessionStatusDetail(JSONObject(postSession(session, "thinking-level/cycle", machineId)))

// ---------- スラッシュコマンド ----------

/** スラッシュコマンド一覧（GET commands）。 */
suspend fun PiWebClient.chatCommands(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): List<SlashCommandInfo> {
    val array = JSONArray(rawRequest("GET", sessionQueryPath(session, "commands", machineId)))
    return List(array.length()) { i ->
        val o = array.optJSONObject(i) ?: JSONObject()
        SlashCommandInfo(
            name = o.optString("name"),
            description = o.optString("description").ifBlank { null },
            argumentHint = o.optString("argumentHint").ifBlank { null },
            source = o.optString("source"),
        )
    }
}

/** コマンド実行（POST commands/run）。text は "/model" のような入力そのまま。 */
suspend fun PiWebClient.chatRunCommand(
    session: SessionInfo,
    text: String,
    machineId: String = defaultMachineId,
): CommandResultInfo {
    val fields = JSONObject().put("text", text)
    return parseCommandResult(JSONObject(postSession(session, "commands/run", machineId, fields)))
}

/** select 型コマンド結果への応答（POST commands/respond）。 */
suspend fun PiWebClient.chatRespondToCommand(
    session: SessionInfo,
    requestId: String,
    value: String,
    machineId: String = defaultMachineId,
): CommandResultInfo {
    val fields = JSONObject().put("requestId", requestId).put("value", value)
    return parseCommandResult(JSONObject(postSession(session, "commands/respond", machineId, fields)))
}

// ---------- ask_user / 拡張ダイアログ ----------

/** ask_user 回答送信（POST ask/submit）。 */
suspend fun PiWebClient.chatSubmitAsk(
    session: SessionInfo,
    askId: String,
    answers: List<AskAnswerInfo>,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val answersArray = JSONArray()
    for (answer in answers) {
        val o = JSONObject()
            .put("id", answer.id)
            .put("values", JSONArray(answer.values))
        answer.otherText?.takeIf { it.isNotBlank() }?.let { o.put("otherText", it) }
        answer.comment?.takeIf { it.isNotBlank() }?.let { o.put("comment", it) }
        answersArray.put(o)
    }
    val fields = JSONObject().put("askId", askId).put("answers", answersArray)
    return parseSessionStatusDetail(JSONObject(postSession(session, "ask/submit", machineId, fields)))
}

/** ask_user キャンセル（POST ask/cancel）。 */
suspend fun PiWebClient.chatCancelAsk(
    session: SessionInfo,
    askId: String,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val fields = JSONObject().put("askId", askId)
    return parseSessionStatusDetail(JSONObject(postSession(session, "ask/cancel", machineId, fields)))
}

/**
 * 拡張ダイアログ回答（POST dialogs/answer）。
 * value は confirm なら Boolean、select / input なら String。
 * 戻り値は生レスポンス JSON（stale 判定と sessionStatus を含む）。
 */
suspend fun PiWebClient.chatAnswerDialog(
    session: SessionInfo,
    dialogId: String,
    value: Any,
    machineId: String = defaultMachineId,
): JSONObject {
    val fields = JSONObject().put("dialogId", dialogId).put("value", value)
    return JSONObject(postSession(session, "dialogs/answer", machineId, fields))
}

/** 拡張ダイアログキャンセル（POST dialogs/cancel）。戻り値は生レスポンス JSON。 */
suspend fun PiWebClient.chatCancelDialog(
    session: SessionInfo,
    dialogId: String,
    machineId: String = defaultMachineId,
): JSONObject {
    val fields = JSONObject().put("dialogId", dialogId)
    return JSONObject(postSession(session, "dialogs/cancel", machineId, fields))
}

// ---------- キュー / セッション操作 / 状態 ----------

/** 状態取得（GET status）。pendingDialogs・queuedMessages を含む詳細版。 */
suspend fun PiWebClient.chatStatus(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val status = JSONObject(rawRequest("GET", sessionQueryPath(session, "status", machineId)))
    // An incomplete response must never be interpreted as an idle session.
    require(status.opt("isStreaming") is Boolean && status.optString("sessionId") == session.id)
    return parseSessionStatusDetail(status)
}

/** キュー全消去（POST queue/clear）。 */
suspend fun PiWebClient.chatClearQueue(
    session: SessionInfo,
    machineId: String = defaultMachineId,
): SessionStatusDetail =
    parseSessionStatusDetail(JSONObject(postSession(session, "queue/clear", machineId)))

/** 警告を閉じる（POST warnings/dismiss）。 */
suspend fun PiWebClient.chatDismissWarning(
    session: SessionInfo,
    dismissId: String,
    machineId: String = defaultMachineId,
): SessionStatusDetail {
    val fields = JSONObject().put("dismissId", dismissId)
    return parseSessionStatusDetail(JSONObject(postSession(session, "warnings/dismiss", machineId, fields)))
}

/** セッション名変更（POST name）。 */
suspend fun PiWebClient.chatRenameSession(
    session: SessionInfo,
    name: String,
    machineId: String = defaultMachineId,
) {
    postSession(session, "name", machineId, JSONObject().put("name", name))
}

/** セッションをアーカイブ（POST archive）。 */
suspend fun PiWebClient.chatArchiveSession(session: SessionInfo, machineId: String = defaultMachineId) {
    check(JSONObject(postSession(session, "archive", machineId)).optBoolean("archived")) { "服务器未确认归档" }
}

/** 子孫ごとアーカイブ（POST archive-tree）。 */
suspend fun PiWebClient.chatArchiveSessionTree(session: SessionInfo, machineId: String = defaultMachineId) {
    require(!session.archived)
    val result = rawRequest("POST", "${machineSessionPath(machineId,session.id)}/archive-tree",
        JSONObject().put("cwd",session.cwd), oneShot = true)
    check(JSONObject(result).opt("archived") == true) { "服务器未确认归档，请先刷新" }
}

/** アーカイブから復元（POST restore）。 */
suspend fun PiWebClient.chatRestoreSession(session: SessionInfo, machineId: String = defaultMachineId) {
    check(JSONObject(postSession(session, "restore", machineId)).optBoolean("restored")) { "服务器未确认恢复" }
}

/** セッション再読み込み（POST reload）。 */
suspend fun PiWebClient.chatReloadSession(session: SessionInfo, machineId: String = defaultMachineId) {
    postSession(session, "reload", machineId)
}

/** 生成停止（POST stop）。abort と違いランタイム自体を止める。 */
suspend fun PiWebClient.chatStopSession(session: SessionInfo, machineId: String = defaultMachineId) {
    postSession(session, "stop", machineId)
}

/** 上流の現在位置を条件付きで変更する。 */
suspend fun PiWebClient.chatNavigateTree(
    session: SessionInfo, target: SessionTreeTarget, instructions: String?,
): SessionTreeNavigation {
    val summary = JSONObject().put("mode", when {
        instructions == null -> "none"
        instructions.isBlank() -> "default"
        else -> "custom"
    })
    if (!instructions.isNullOrBlank()) summary.put("instructions", instructions)
    val fields = JSONObject().put("targetId", target.id)
        .put("expectedLeafId", target.expectedLeafId ?: JSONObject.NULL)
        .put("summary", summary)
    val result = JSONObject(postSession(session, "tree/navigate", defaultMachineId, fields))
    val cancelled = result.getBoolean("cancelled")
    return SessionTreeNavigation(cancelled, if (cancelled) null else result.opt("editorText") as? String)
}

/** 元のセッションを残し、指定位置から新しいセッションを作る。 */
suspend fun PiWebClient.chatForkTree(session: SessionInfo, target: SessionTreeTarget): SessionTreeFork {
    val fields = JSONObject().put("entryId", target.id)
        .put("expectedLeafId", target.expectedLeafId ?: JSONObject.NULL)
    val result = JSONObject(postSession(session, "tree/fork", defaultMachineId, fields))
    if (result.getBoolean("cancelled")) return SessionTreeFork(true, null, null)
    return SessionTreeFork(false, PiWebClient.parseSessionInfo(result.getJSONObject("session")), result.opt("promptDraft") as? String)
}

// Upstream only deletes archived sessions. Even a 200 response may contain a per-session failure.
internal suspend fun PiWebClient.deleteArchivedSession(session: SessionInfo) {
    require(session.archived) { "请先归档会话" }
    val ref = JSONObject().put("id", session.id).put("cwd", session.cwd)
    val result = JSONObject(rawRequest("POST", "${machineApiPath(defaultMachineId)}/sessions/bulk/delete-archived",
        JSONObject().put("sessions", JSONArray().put(ref))))
    val failures = result.getJSONArray("failures")
    if (failures.length() > 0) throw PiWebException(failures.getJSONObject(0).optString("error", "删除失败"))
    val deleted = result.getJSONArray("deletedSessionIds")
    check(result.optBoolean("deleted") && deleted.length() == 1 && deleted.getString(0) == session.id) {
        "服务器未确认删除该会话，请刷新列表"
    }
}

internal data class SessionNotice(
    val id: String,
    val message: String,
    val severity: String,
    val order: Long,
    val truncated: Boolean = false,
)

internal data class NoticeInbox(
    val daemon: String,
    val revision: Long,
    val notices: List<SessionNotice>,
    val discarded: Int,
    val through: Long,
    val overflow: Long,
)

private fun parseNotice(raw: JSONObject) = SessionNotice(
    raw.getString("id"), raw.getString("message"), raw.getString("severity"),
    raw.getLong("order"), raw.optBoolean("truncated"),
)

private fun JSONObject.forSession(session: SessionInfo): Boolean {
    val summary = optJSONObject("summary") ?: return false
    return summary.optString("sessionId") == session.id && summary.optString("cwd") == session.cwd
}

private fun parseInbox(root: JSONObject, session: SessionInfo, notices: List<SessionNotice>): NoticeInbox {
    require(root.forSession(session)) { "通知不属于当前会话" }
    val summary = root.getJSONObject("summary")
    val through = root.getJSONObject("dismissThrough")
    return NoticeInbox(
        root.getString("daemonInstanceId"), summary.getLong("inboxRevision"),
        notices.sortedByDescending { it.order }, summary.optInt("discardedCount"),
        through.getLong("order"), through.getLong("overflowWatermark"),
    )
}

/** Missing revisions and daemon replacement require a new snapshot. */
internal fun NoticeInbox.applyDelta(session: SessionInfo, event: JSONObject): NoticeInbox? {
    if (!event.forSession(session)) return this
    if (event.optString("daemonInstanceId") != daemon) return null
    val summary = event.getJSONObject("summary")
    val next = summary.getLong("inboxRevision")
    if (next <= revision) return this
    if (next != revision + 1) return null
    val delta = event.getJSONObject("delta")
    val updated = when (delta.getString("kind")) {
        "added" -> {
            val item = parseNotice(delta.getJSONObject("notification"))
            listOf(item) + notices.filterNot { it.id == item.id || it.id == delta.optString("evictedNotificationId") }
        }
        "dismissed" -> {
            val ids = delta.getJSONArray("notificationIds")
            val removed = List(ids.length()) { ids.getString(it) }.toSet()
            notices.filterNot { it.id in removed }
        }
        "cleared" -> emptyList()
        else -> return null
    }
    if (updated.size != summary.getInt("retainedCount")) return null
    return parseInbox(event, session, updated)
}

internal suspend fun PiWebClient.sessionNotices(
    session: SessionInfo,
    dismissFrom: NoticeInbox? = null,
    notificationId: String? = null,
): NoticeInbox {
    val json = if (dismissFrom == null) {
        rawRequest("GET", sessionQueryPath(session, "notifications", defaultMachineId))
    } else {
        val fields = JSONObject().put("daemonInstanceId", dismissFrom.daemon)
        val action = if (notificationId != null) {
            fields.put("notificationId", notificationId)
            "dismiss"
        } else {
            fields.put("throughOrder", dismissFrom.through).put("throughOverflowWatermark", dismissFrom.overflow)
            "dismiss-all"
        }
        postSession(session, "notifications/$action", defaultMachineId, fields)
    }
    val root = JSONObject(json)
    val items = root.getJSONArray("notifications")
    return parseInbox(root, session, List(items.length()) { parseNotice(items.getJSONObject(it)) })
}
