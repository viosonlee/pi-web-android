package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.ChatMessage

/** LazyColumn のヘッダーはメッセージのインデックスに含めない。 */
internal data class TranscriptViewport(val messageIndex: Int, val scrollOffset: Int) {
    fun afterPrepend(addedVisibleRows: Int, headerCount: Int): Int =
        messageIndex + addedVisibleRows + headerCount
}

internal fun restoreTranscriptRow(previous: ChatMessage, fresh: List<ChatMessage>): Int =
    fresh.indexOfFirst { candidate ->
        candidate.role == previous.role && when {
            previous.entryId != null -> candidate.entryId == previous.entryId
            previous.streamId != null -> candidate.streamId == previous.streamId
            else -> candidate == previous
        }
    }
