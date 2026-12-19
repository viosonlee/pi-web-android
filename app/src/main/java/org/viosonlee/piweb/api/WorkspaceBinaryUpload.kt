package org.viosonlee.piweb.api

import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

internal class WorkspaceUploadUnconfirmed(cause: Throwable? = null) : IOException("未确认保存，请刷新原目录核对", cause)

internal data class WorkspaceUploadProgress(val sentBytes: Long, val totalBytes: Long?) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0 }?.let { (sentBytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
}

/** ファイル選択元が返す名前は単一のファイル名に限定する。 */
internal fun uploadDestination(directory: String, fileName: String): String {
    val name = fileName.trim()
    require(name.isNotEmpty() && name != "." && name != "..") { "请输入有效的文件名" }
    require(name.none { it == '/' || it == '\\' || it.isISOControl() }) { "文件名不能包含路径或控制字符" }
    require(directory.isEmpty() || directory.split('/').all { part ->
        part.isNotEmpty() && part != "." && part != ".." && part.none { it == '\\' || it.isISOControl() }
    }) { "上传目录无效" }
    val path = if (directory.isEmpty()) name else "$directory/$name"
    val first = path.substringBefore('/')
    require(first != "~" && !Regex("^[A-Za-z]:").containsMatchIn(first) && path.length <= 4096) { "上传目标必须在当前工作区内" }
    return path
}

internal fun binaryUploadRoute(machineId: String, projectId: String, workspaceId: String, path: String): String =
    "${machineWorkspacePath(machineId, projectId, workspaceId)}/file?path=" +
        URLEncoder.encode(path, "UTF-8").replace("+", "%20") + "&createDirs=false&overwrite=false"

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
