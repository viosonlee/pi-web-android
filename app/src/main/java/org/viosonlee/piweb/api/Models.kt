package org.viosonlee.piweb.api

data class ServerProfile(
    val name: String,
    val baseUrl: String,
    /** Full Cookie header value for the reverse-proxy gate, e.g. "pi_auth=...". */
    val cookie: String,
)

data class Project(val id: String, val name: String, val path: String)

data class Workspace(
    val id: String,
    val projectId: String,
    val path: String,
    val label: String,
    val isMain: Boolean,
    val removal: WorkspaceRemovalOffer? = null,
    val attachmentsFolder: String? = null,
    val uploadsFolder: String? = null,
    val provider: WorkspaceProviderIdentity = WorkspaceProviderIdentity.Folder,
    val infoIdentityVerified: Boolean = true,
    val routeIdentityVerified: Boolean = true,
)

data class SessionInfo(
    val id: String,
    val cwd: String,
    val name: String?,
    val created: String,
    val modified: String,
    val messageCount: Int,
    val firstMessage: String,
    val archived: Boolean,
    val path: String = "",
    val parentSessionPath: String? = null,
    val agentSubsession: Boolean = false,
) {
    val title: String get() = name?.takeIf { it.isNotBlank() } ?: firstMessage.ifBlank { id }
}

enum class PartKind { TEXT, THINKING, TOOL_CALL, TOOL_RESULT, IMAGE, OTHER }

data class ChatPart(
    val kind: PartKind,
    val text: String,
    val toolName: String? = null,
    val image: SessionImage? = null,
)

data class ChatMessage(
    val role: String,
    val parts: List<ChatPart>,
    val entryId: String? = null,
    /** ストリーミング中の assistant 行、またはツール行の toolCallId。message.end の照合に使う。 */
    val streamId: String? = null,
    val customLabel: String? = null,
    val privateRecord: PrivateRecord? = null,
) {
    val plainText: String get() = parts.joinToString("\n") { it.text }
}

data class SessionStatus(
    val isStreaming: Boolean,
    val isCompacting: Boolean,
    val modelLabel: String?,
    val thinkingLevel: String?,
    val pendingDialogs: List<PendingDialogInfo> = emptyList(),
    val isBashRunning: Boolean = false,
    val pendingMessageCount: Int = 0,
    val queue: List<QueuedMessageInfo> = emptyList(),
    val warnings: List<SessionWarning> = emptyList(),
) {
    internal fun openDialog(dialog: PendingDialogInfo): SessionStatus {
        if (dialog.dialogId.isBlank() || pendingDialogs.any { it.dialogId == dialog.dialogId }) return this
        return copy(pendingDialogs = pendingDialogs + dialog)
    }

    internal fun closeDialog(dialogId: String): SessionStatus =
        copy(pendingDialogs = pendingDialogs.filterNot { it.dialogId == dialogId })
}

internal data class TranscriptSnapshot(
    val page: TranscriptHistoryPage,
    val status: SessionStatus,
    val seq: Long,
    val partial: ChatMessage?,
    val ask: AskRequestInfo? = null,
) {
    val messages: List<ChatMessage> get() = page.messages
}

/** saveAttachments の戻り値。path はワークスペース相対。 */
data class SavedAttachment(val path: String, val mimeType: String, val size: Long)
