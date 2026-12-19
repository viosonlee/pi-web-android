package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject

data class SessionWarning(val message: String, val dismiss: String?)

internal fun isShellInput(text: String) = text.trimStart().let { it.startsWith("!") && !it.startsWith("!@") }

internal suspend fun PiWebClient.shell(session: SessionInfo, text: String) {
    require(isShellInput(text))
    rawRequest("POST", "${machineSessionPath(defaultMachineId, session.id)}/shell",
        JSONObject().put("cwd", session.cwd).put("text", text), oneShot = true)
}

internal suspend fun PiWebClient.sessionAction(
    session: SessionInfo, action: String, queue: List<QueuedMessageInfo> = emptyList(), index: Int = -1,
    dismiss: String? = null,
): SessionStatus {
    val body = JSONObject().put("cwd", session.cwd)
    val path = when (action) {
        "dismiss" -> {
            require(!dismiss.isNullOrBlank())
            body.put("dismissId", dismiss)
            "warnings/dismiss"
        }
        "clear" -> "queue/clear"
        "toggle", "edit", "remove" -> {
            require(index in queue.indices)
            val expected = JSONArray()
            for (item in queue) {
                require(item.kind == "steer" || item.kind == "followUp")
                val row = JSONObject().put("kind", item.kind).put("text", item.text)
                if (item.hasAttachments) row.put("hasAttachments", true)
                if (item.attachmentCount > 0) row.put("attachmentCount", item.attachmentCount)
                expected.put(row)
            }
            body.put("action", action).put("expectedQueue", expected).put("index", index)
            "queue/message"
        }
        else -> error("未知的队列操作")
    }
    val raw = rawRequest("POST", "${machineSessionPath(defaultMachineId,session.id)}/$path", body, oneShot = true)
    return PiWebClient.parseStatus(JSONObject(raw))
}

internal fun shellStart(event: JSONObject): ChatMessage {
    val prefix = if (event.optBoolean("excludeFromContext")) "不加入上下文\n\n" else ""
    return ChatMessage("bash", listOf(ChatPart(PartKind.TEXT, "$prefix$ ${event.optString("command")}")),
        entryId = event.opt("entryId") as? String)
}

internal fun shellFinish(row: ChatMessage, event: JSONObject): ChatMessage {
    val output = (event.opt("output") as? String).orEmpty()
    val notes = buildList {
        if (output.isNotEmpty() && (row.parts.size == 1 || event.optBoolean("isError") && !row.plainText.endsWith(output))) add(output)
        if (row.parts.size == 1 && output.isEmpty()) add("无输出")
        if (event.optBoolean("isError")) add("命令失败")
        if (!event.isNull("exitCode")) add("退出码 ${event.opt("exitCode")}")
        if (event.optBoolean("cancelled")) add("已取消")
        if (event.optBoolean("truncated")) add("输出已截断")
        (event.opt("fullOutputPath") as? String)?.takeIf { it.isNotBlank() }?.let { add("完整输出 · $it") }
    }
    return row.copy(parts = row.parts + notes.map { ChatPart(PartKind.TEXT, it) })
}

internal fun MutableList<ChatMessage>.shellEvent(event: JSONObject) {
    when (event.optString("type")) {
        "shell.start" -> add(shellStart(event))
        "shell.chunk" -> {
            val chunk = event.optString("chunk")
            if (lastOrNull()?.role != "bash") add(ChatMessage("bash", listOf(ChatPart(PartKind.TEXT, ""))))
            val row = last()
            val previous = row.parts.getOrNull(1)?.text.orEmpty()
            this[lastIndex] = row.copy(parts = row.parts.take(1) + ChatPart(PartKind.TEXT, previous + chunk))
        }
        "shell.end" -> if (lastOrNull()?.role == "bash") this[lastIndex] = shellFinish(last(), event)
    }
}
