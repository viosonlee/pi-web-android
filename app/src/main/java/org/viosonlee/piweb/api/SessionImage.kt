package org.viosonlee.piweb.api

import java.net.URLEncoder

internal const val MAX_SESSION_IMAGE_BYTES = 10L * 1024L * 1024L
private val mediaIdPattern = Regex("[0-9a-f]{64}")

sealed interface SessionImage {
    @ConsistentCopyVisibility
    data class Reference internal constructor(val mediaId: String) : SessionImage
    data class Inline(val data: String) : SessionImage

    companion object {
        internal fun from(mediaId: String, data: String, byteSize: Long): SessionImage? = when {
            mediaIdPattern.matches(mediaId) && byteSize <= MAX_SESSION_IMAGE_BYTES ->
                Reference(mediaId)
            data.isNotBlank() && data.length <= ((MAX_SESSION_IMAGE_BYTES + 2) / 3) * 4 ->
                Inline(data)
            else -> null
        }
    }
}

internal fun sessionImagePath(session: SessionInfo, media: SessionImage.Reference, machineId: String): String {
    require(mediaIdPattern.matches(media.mediaId))
    return machineSessionPath(machineId, session.id) +
        "/media/${media.mediaId}?cwd=${URLEncoder.encode(session.cwd, "UTF-8")}"
}
