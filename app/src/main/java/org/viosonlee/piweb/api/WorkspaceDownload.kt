package org.viosonlee.piweb.api

import java.io.File
import java.io.IOException
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

internal data class WorkspaceDownloadProgress(val bytes: Long, val total: Long?)

/** The caller owns a fresh app-private temporary file and deletes it after use. */
internal suspend fun PiWebClient.downloadWorkspaceFile(
    projectId: String,
    workspaceId: String,
    path: String,
    scratch: File,
    onProgress: (WorkspaceDownloadProgress) -> Unit,
): Long {
    require(path.isNotBlank() && '\u0000' !in path)
    val queryPath = URLEncoder.encode(path, "UTF-8")
    val route = machineWorkspacePath(defaultMachineId, projectId, workspaceId)
    val call = newWorkspaceDownloadCall("$route/file/preview?path=$queryPath&download=1")
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                scratch.delete()
                if (continuation.isActive) continuation.resumeWithException(PiWebException("下载连接中断"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (it.code != 200) throw PiWebException("服务器拒绝下载（HTTP ${it.code}）")
                        if (!it.header("Content-Disposition").orEmpty().substringBefore(';').trim()
                                .equals("attachment", ignoreCase = true)) {
                            throw PiWebException("服务器未返回可下载的文件")
                        }
                        val body = it.body ?: throw PiWebException("服务器未返回文件内容")
                        val expected = body.contentLength().takeIf { size -> size >= 0 }
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        if (!continuation.isActive) throw IOException("cancelled")
                        onProgress(WorkspaceDownloadProgress(received, expected))
                        scratch.outputStream().buffered().use { output ->
                            val source = body.byteStream()
                            while (continuation.isActive) {
                                val count = source.read(buffer)
                                if (count == -1) break
                                if (count == 0) continue
                                output.write(buffer, 0, count)
                                received += count
                                onProgress(WorkspaceDownloadProgress(received, expected))
                            }
                        }
                        if (!continuation.isActive || expected != null && expected != received) {
                            throw IOException("download incomplete")
                        }
                        received
                    }
                }
                val length = result.getOrNull()
                if (length != null && continuation.isActive) continuation.resume(length)
                else {
                    scratch.delete()
                    if (continuation.isActive) {
                        val failure = result.exceptionOrNull()
                        continuation.resumeWithException(failure as? PiWebException ?: PiWebException("下载未完整，未保存文件"))
                    }
                }
            }
        })
    }
}
