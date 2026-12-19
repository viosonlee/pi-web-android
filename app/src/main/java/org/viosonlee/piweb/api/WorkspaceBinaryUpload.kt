package org.viosonlee.piweb.api

import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject

internal class WorkspaceUploadUnconfirmed(cause: Throwable? = null) : IOException("未确认保存，请查看目标目录核对", cause)

internal data class WorkspaceUploadProgress(val sentBytes: Long, val totalBytes: Long?) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0 }?.let { (sentBytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
}

/** ファイル選択元が返す名前は単一のファイル名に限定する。 */
internal fun uploadDestination(directory: String, fileName: String): String {
    val name = fileName.trim()
    require(name.isNotEmpty() && name != "." && name != "..") { "请输入有效的文件名" }
    require(name.none { it == '/' || it == '\\' || it.isISOControl() }) { "文件名不能包含路径或控制字符" }
    validateUploadDirectory(directory)
    val path = if (directory.isEmpty()) name else "$directory/$name"
    val first = path.substringBefore('/')
    require(first != "~" && !Regex("^[A-Za-z]:").containsMatchIn(first) && path.length <= 4096) { "上传目标必须在当前工作区内" }
    return path
}

internal const val BUILTIN_UPLOAD_FOLDER = ".pi-web/uploads"

internal fun uploadFolderPreference(effectiveConfig: JSONObject?): String? =
    effectiveConfig?.optJSONObject("uploads")?.opt("defaultFolder") as? String

private const val MAX_UPLOAD_CONFIG_BYTES = 256L * 1024

/** Optional gateway-wide suggestion; do not wait for the settings screen's longer timeout. */
internal suspend fun PiWebClient.gatewayUploadFolder(): String = suspendCancellableCoroutine { continuation ->
    val call = newScopedReadCall("api/config", "GET").also {
        it.timeout().timeout(3, TimeUnit.SECONDS)
    }
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.success(BUILTIN_UPLOAD_FOLDER))
        }

        override fun onResponse(call: Call, response: Response) {
            val suggestion = runCatching {
                response.use {
                    if (!it.isSuccessful) return@use null
                    val bytes = it.peekBody(MAX_UPLOAD_CONFIG_BYTES + 1).bytes()
                    if (bytes.size > MAX_UPLOAD_CONFIG_BYTES) return@use null
                    uploadFolderPreference(JSONObject(bytes.decodeToString()).optJSONObject("effectiveConfig"))
                }
            }.getOrNull()
            continuation.resumeWith(Result.success(suggestion ?: BUILTIN_UPLOAD_FOLDER))
        }
    })
}

/** Trim the same outer spacing as Web without hiding a raw control character. */
internal fun normalizeUploadReviewDirectory(directory: String): String {
    require(directory.length <= 4096 && directory.none { it.isISOControl() }) {
        "上传目录必须是工作区内的相对路径（留空为根目录）"
    }
    // ECMAScript trim also removes the Unicode byte order mark.
    return directory.trim { it.isWhitespace() || it == '\uFEFF' }.also(::validateUploadDirectory)
}

/** Empty is the workspace root. Validate the exact directory passed to the upload batch. */
internal fun validateUploadDirectory(directory: String) {
    require(directory.length <= 4096 && (directory.isEmpty() || (
        directory.split('/').all { part ->
            part.isNotEmpty() && part != "." && part != ".." &&
                !part.any { it == '\\' || it.isISOControl() }
        } && directory.substringBefore('/').let { first ->
            first != "~" && !Regex("^[A-Za-z]:").containsMatchIn(first)
        }
    ))) { "上传目录必须是工作区内的相对路径（留空为根目录）" }
}

internal fun binaryUploadRoute(
    machineId: String, projectId: String, workspaceId: String, path: String, createDirs: Boolean, overwrite: Boolean,
): String =
    "${machineWorkspacePath(machineId, projectId, workspaceId)}/file?path=" +
        URLEncoder.encode(path, "UTF-8").replace("+", "%20") + "&createDirs=$createDirs&overwrite=$overwrite"

/** 選択ファイルだけをストリームし、メモリーには一チャンクだけ置く。 */
internal class WorkspaceUploadBody(
    private val expectedBytes: Long?,
    private val open: () -> InputStream,
    private val onProgress: (WorkspaceUploadProgress) -> Unit,
) : RequestBody() {
    private val cancelled = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val active = AtomicReference<InputStream?>(null)

    override fun contentType(): MediaType = "application/octet-stream".toMediaType()
    override fun contentLength(): Long = expectedBytes ?: -1L
    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        check(started.compareAndSet(false, true)) { "Upload body cannot be replayed" }
        checkNotCancelled()
        val input = try {
            open()
        } catch (e: Exception) {
            throw IOException("无法打开所选文件", e)
        }
        active.set(input)
        try {
            checkNotCancelled()
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            onProgress(WorkspaceUploadProgress(0, expectedBytes))
            while (true) {
                checkNotCancelled()
                val count = input.read(buffer)
                checkNotCancelled()
                if (count == -1) break
                if (count == 0) continue
                sent += count
                if (expectedBytes != null && sent > expectedBytes) throw IOException("文件大小变了，请重新选择")
                sink.write(buffer, 0, count)
                onProgress(WorkspaceUploadProgress(sent, expectedBytes))
            }
            if (expectedBytes != null && sent != expectedBytes) throw IOException("文件大小变了，请重新选择")
        } finally {
            if (active.compareAndSet(input, null)) runCatching { input.close() }
        }
    }

    fun cancel() {
        cancelled.set(true)
        // Provider の read が止まっていても、UI を塞がずストリームを閉じる。
        active.getAndSet(null)?.let { input ->
            Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { runCatching { input.close() } })
        }
    }

    private fun checkNotCancelled() {
        if (cancelled.get()) throw IOException("上传已取消")
    }
}
