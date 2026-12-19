package org.viosonlee.piweb.api

import java.io.Closeable
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject

private const val AUDIO_PLUGIN = "pi-web.audio"
private const val MAX_MANIFEST_BYTES = 2L * 1024 * 1024
private const val WINDOW_BYTES = 128 * 1024
private const val MAX_EXACT_SIZE = 9_007_199_254_740_991L
private val RANGE_HEADER = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

internal fun workspaceAudioMime(path: String): String? =
    when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        else -> null
    }

internal suspend fun PiWebClient.workspaceAudioSource(
    projectId: String, workspaceId: String, path: String,
): WorkspaceAudioSource {
    val mime = workspaceAudioMime(path) ?: throw IOException("不支持的音频格式")
    if (path.isEmpty() || path.length > 4096 || '\u0000' in path || path.split('/', '\\').contains("..")) {
        throw IOException("无效的音频路径")
    }
    val input = JSONObject().put("path", path).toString()
    if (input.toByteArray().size > 4096) throw IOException("音频路径过长")
    val plugin = workspaceAudioCapability()
    val revision = (plugin.opt("backendRevision") as? String)?.takeIf { it.isNotBlank() && it.length <= 512 }
    if (plugin.opt("pairedResourceVersion") != 1 || revision == null) throw IOException("音频预览插件不可用")
    currentCoroutineContext().ensureActive()
    val prefix = machineApiPath(defaultMachineId)
    val ordinaryScope = machineWorkspacePath(defaultMachineId, projectId, workspaceId).removePrefix("$prefix/")
    fun param(value: String) = URLEncoder.encode(value, "UTF-8")
    val route = "$prefix/paired-plugin-backends/$AUDIO_PLUGIN/$ordinaryScope/resources/audio.read" +
        "?revision=${param(revision)}&input=${param(input)}"
    return WorkspaceAudioSource(mime) { start, end -> newWorkspaceAudioCall(route, start, end) }
}

private suspend fun PiWebClient.workspaceAudioCapability(): JSONObject = suspendCancellableCoroutine { result ->
    val prefix = if (defaultMachineId == LOCAL_MACHINE_ID) "" else "${machineApiPath(defaultMachineId)}/"
    val call = newScopedReadCall("${prefix}pi-web-plugins/manifest.json", "GET")
    result.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (result.isActive) result.resumeWithException(IOException("无法读取音频预览能力"))
        }

        override fun onResponse(call: Call, response: Response) {
            val value = runCatching {
                response.use {
                    if (!it.isSuccessful) throw IOException("无法读取音频预览能力")
                    val bytes = it.peekBody(MAX_MANIFEST_BYTES + 1).bytes()
                    if (bytes.size > MAX_MANIFEST_BYTES) throw IOException("插件列表过长")
                    val list = JSONObject(bytes.decodeToString()).getJSONArray("plugins")
                    (0 until list.length()).mapNotNull(list::optJSONObject)
                        .singleOrNull { entry -> entry.opt("id") == AUDIO_PLUGIN }
                        ?: throw IOException("当前机器未启用音频预览插件")
                }
            }
            if (result.isActive) value.fold(result::resume, result::resumeWithException)
        }
    })
}

/** A single bounded window; closing can cancel I/O without waiting for the decoder's lock. */
internal class WorkspaceAudioSource(
    private val expectedMime: String,
    private val createCall: (start: Long, end: Long) -> Call,
) : Closeable {
    private class Window(val start: Long, val total: Long, val data: ByteArray)
    private val readLock = Any()
    private val callLock = Any()
    private var closed = false
    private var active: Call? = null
    private var cache: Window? = null

    fun size(): Long = synchronized(readLock) {
        requireOpen()
        cache?.total ?: fetch(0, 0, null).also { cache = it }.total
    }

    fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = synchronized(readLock) {
        require(position >= 0 && offset >= 0 && size >= 0 && offset <= buffer.size && size <= buffer.size - offset)
        requireOpen()
        if (size == 0) return@synchronized 0
        val total = this.size()
        if (position >= total) return@synchronized -1
        val old = checkNotNull(cache)
        val available = old.data.size - (position - old.start)
        val window = if (position >= old.start && available > 0) old else {
            val last = position + minOf(WINDOW_BYTES.toLong(), total - position) - 1
            fetch(position, last, total).also { cache = it }
        }
        val from = (position - window.start).toInt()
        val count = minOf(window.data.size - from, size)
        requireOpen()
        window.data.copyInto(buffer, offset, from, from + count)
        count
    }

    private fun fetch(start: Long, end: Long, knownSize: Long?): Window {
        val call = synchronized(callLock) {
            if (closed) throw IOException("音频预览已关闭")
            createCall(start, end).also { active = it }
        }
        try {
            return call.execute().use { response ->
                if (response.code != 206) throw IOException("无法读取音频范围")
                val rangeValues = response.headers.values("Content-Range")
                val match = rangeValues.singleOrNull()?.let(RANGE_HEADER::matchEntire)
                    ?: throw IOException("音频范围响应无效")
                val (first, last, total) = match.destructured.toList().map {
                    it.toLongOrNull() ?: throw IOException("音频范围响应无效")
                }
                if (first != start || last != end || total !in 1..MAX_EXACT_SIZE || last >= total ||
                    knownSize != null && knownSize != total) throw IOException("音频范围或文件大小已变化")
                val encoding = response.headers.values("Content-Encoding")
                val mime = response.headers.values("Content-Type").singleOrNull()?.substringBefore(';')?.trim()
                if (encoding.isNotEmpty() && !(encoding.size == 1 && encoding[0].equals("identity", true)) ||
                    !expectedMime.equals(mime, ignoreCase = true)) throw IOException("音频响应格式无效")
                val count = end - start + 1
                if (count !in 1..WINDOW_BYTES.toLong() ||
                    response.headers.values("Content-Length").singleOrNull()?.toLongOrNull() != count) {
                    throw IOException("音频范围长度无效")
                }
                val stream = response.body?.byteStream() ?: throw IOException("音频响应为空")
                val bytes = ByteArray(count.toInt())
                var done = 0
                while (done < bytes.size) {
                    val read = stream.read(bytes, done, bytes.size - done)
                    if (read <= 0) throw IOException("音频响应不完整")
                    done += read
                }
                if (stream.read() != -1) throw IOException("音频响应太长")
                requireOpen()
                Window(start, total, bytes)
            }
        } finally {
            synchronized(callLock) { if (active === call) active = null }
        }
    }

    private fun requireOpen() {
        if (synchronized(callLock) { closed }) throw IOException("音频预览已关闭")
    }

    override fun close() {
        val old = synchronized(callLock) {
            if (closed) return
            closed = true
            active.also { active = null }
        }
        old?.cancel()
    }
}
