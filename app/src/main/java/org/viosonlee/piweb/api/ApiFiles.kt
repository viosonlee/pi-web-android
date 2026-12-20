package org.viosonlee.piweb.api

import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject

/**
 * ワークスペースのファイル操作 API。
 *
 * 上流契約: src/client/src/api/clients.ts の workspacesApi、
 * 型は src/shared/pluginApiTypes.ts（FileTreeResponse / FileContentResponse 等）。
 * パスはすべてワークスペース相対（ルートは空文字）。
 */

data class FileEntry(
    val name: String,
    val path: String,
    /** "file" / "directory" / "symlink" */
    val type: String,
    val size: Long?,
    val modifiedAt: String?,
) {
    val isDirectory: Boolean get() = type == "directory"
}

data class FileTree(
    val path: String,
    val entries: List<FileEntry>,
    val truncated: Boolean,
)

data class FileContent(
    val path: String,
    val language: String?,
    /** "image" / "html" / "pdf" / "markdown"、通常テキストは null */
    val mediaType: String?,
    val mimeType: String?,
    val size: Long,
    val modifiedAt: String,
    val content: String,
    val truncated: Boolean,
    val binary: Boolean,
)

private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun workspacePrefix(projectId: String, workspaceId: String, machineId: String): String =
    machineWorkspacePath(machineId, projectId, workspaceId)

/** ディレクトリ一覧。metadata=full でサイズと更新時刻も取得する。 */
suspend fun PiWebClient.fileTree(
    projectId: String,
    workspaceId: String,
    path: String = "",
    machineId: String = defaultMachineId,
    requireExactDirectory: Boolean = false,
): FileTree {
    val root = JSONObject(
        rawRequest(
            "GET",
            "${workspacePrefix(projectId, workspaceId, machineId)}/tree?path=${enc(path)}&metadata=full",
        ),
    )
    if (requireExactDirectory && root.opt("path") != path) {
        throw PiWebException("服务器未返回预期的目录")
    }
    val array = root.optJSONArray("entries")
    val entries = if (array == null) {
        emptyList()
    } else {
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            FileEntry(
                name = o.optString("name"),
                path = if (requireExactDirectory) (o.opt("path") as? String).orEmpty()
                    else o.optString("path"),
                type = if (requireExactDirectory) (o.opt("type") as? String).orEmpty()
                    else o.optString("type", "file"),
                size = if (o.has("size") && !o.isNull("size")) o.optLong("size") else null,
                modifiedAt = o.optString("modifiedAt").ifBlank { null },
            )
        }
    }
    return FileTree(
        path = root.optString("path", path),
        entries = entries.sortedWith(
            compareByDescending<FileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() },
        ),
        truncated = root.optBoolean("truncated"),
    )
}

/** ファイル内容の取得。バイナリ・画像は binary/mediaType で判別する。 */
suspend fun PiWebClient.readFile(
    projectId: String,
    workspaceId: String,
    path: String,
    machineId: String = defaultMachineId,
    requireExactPath: Boolean = false,
    exactPreviewError: String = "无法打开上传结果",
): FileContent {
    val route = "${workspacePrefix(projectId, workspaceId, machineId)}/file?path=${enc(path)}"
    val o = if (requireExactPath) readConfirmedFilePreview(route, path, exactPreviewError) else JSONObject(rawRequest("GET", route))
    return FileContent(
        path = o.optString("path", path),
        language = o.optString("language").ifBlank { null },
        mediaType = o.optString("mediaType").ifBlank { null },
        mimeType = o.optString("mimeType").ifBlank { null },
        size = o.optLong("size"),
        modifiedAt = o.optString("modifiedAt"),
        content = o.optString("content"),
        truncated = o.optBoolean("truncated"),
        binary = o.optBoolean("binary"),
    )
}

// The pinned server reads at most 512 KiB before encoding it as JSON; allow for six-byte escapes.
private const val MAX_CONFIRMED_UPLOAD_PREVIEW_JSON = 4L * 1024 * 1024

private suspend fun PiWebClient.readConfirmedFilePreview(route: String, expectedPath: String, problem: String): JSONObject =
    suspendCancellableCoroutine { result ->
        val call = newScopedReadCall(route, "GET")
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                result.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                result.resumeWith(runCatching {
                    response.use {
                        if (!it.isSuccessful) throw PiWebException("$problem（HTTP ${it.code}）")
                        val bytes = it.peekBody(MAX_CONFIRMED_UPLOAD_PREVIEW_JSON + 1).bytes()
                        if (bytes.size > MAX_CONFIRMED_UPLOAD_PREVIEW_JSON) throw PiWebException("文件预览回执过大")
                        JSONObject(bytes.decodeToString(throwOnInvalidSequence = true)).also { reply ->
                            if ((reply.opt("path") as? String) != expectedPath) {
                                throw PiWebException("服务器未返回预期的文件路径，$problem")
                            }
                        }
                    }
                })
            }
        })
    }

/**
 * プレビュー用の生バイト列取得（上流 workspaceFilePreviewPath）。
 * file JSON の content は画像・PDF では空文字のため、実バイトはここから取る。
 */
suspend fun PiWebClient.filePreviewBytes(
    projectId: String,
    workspaceId: String,
    path: String,
    maxBytes: Long,
    machineId: String = defaultMachineId,
): ByteArray = rawBytes(
    "${workspacePrefix(projectId, workspaceId, machineId)}/file/preview?path=${enc(path)}",
    maxBytes,
)

/**
 * ファイル書き込み（PUT text/plain）。
 * createDirs 既定 true（mkdir -p 相当）、overwrite 既定 true。
 * 新規作成で上書きを避けたい場合は overwrite=false。
 */
suspend fun PiWebClient.writeFile(
    projectId: String,
    workspaceId: String,
    path: String,
    content: String,
    createDirs: Boolean = true,
    overwrite: Boolean = true,
    machineId: String = defaultMachineId,
) {
    val params = StringBuilder("path=").append(enc(path))
    if (!createDirs) params.append("&createDirs=false")
    if (!overwrite) params.append("&overwrite=false")
    rawRequest(
        "PUT",
        "${workspacePrefix(projectId, workspaceId, machineId)}/file?$params",
        textBody = content,
    )
}

/** 上流と同じ単一 PUT。ファイルの置換とフォルダー作成は確認済みバッチの指定に従う。 */
internal suspend fun PiWebClient.uploadWorkspaceFile(
    projectId: String,
    workspaceId: String,
    directory: String,
    fileName: String,
    size: Long?,
    createDirs: Boolean,
    overwrite: Boolean,
    open: () -> InputStream,
    onProgress: (WorkspaceUploadProgress) -> Unit,
): String {
    val path = uploadDestination(directory, fileName)
    val body = WorkspaceUploadBody(size, open, onProgress)
    val call = newWorkspaceUploadCall(
        binaryUploadRoute(defaultMachineId, projectId, workspaceId, path, createDirs, overwrite), body,
    )
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            call.cancel()
            body.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(WorkspaceUploadUnconfirmed(e)))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) {
                            val detail = runCatching {
                                JSONObject(it.peekBody(4096).string()).optString("error")
                            }.getOrDefault("")
                            throw when {
                                it.code in setOf(400, 409) && detail == "File already exists: $path" ->
                                    PiWebException("同名文件已存在，未覆盖。请更换文件名。")
                                it.code == 413 -> PiWebException("文件超过服务器允许的上传大小")
                                it.code == 401 || it.code == 403 -> PiWebException("没有上传权限，请确认服务器认证")
                                // The upstream handler can return a generic error after writing bytes.
                                else -> WorkspaceUploadUnconfirmed()
                            }
                        }
                        val reply = try {
                            val bytes = it.peekBody(65_537).bytes()
                            if (bytes.size > 65_536) throw IOException("上传回执超出大小上限")
                            JSONObject(bytes.decodeToString())
                        } catch (e: Exception) {
                            throw WorkspaceUploadUnconfirmed(e)
                        }
                        val created = reply.opt("created") as? Boolean
                        if (reply.opt("path") != path || created == null || (!created && !overwrite)) {
                            throw WorkspaceUploadUnconfirmed()
                        }
                        path
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }
}

/**
 * ディレクトリ作成。上流に mkdir 専用 API は無いため、
 * createDirs 付き書き込みで配下に .gitkeep を作って実現する。
 */
suspend fun PiWebClient.createDirectory(
    projectId: String,
    workspaceId: String,
    path: String,
    machineId: String = defaultMachineId,
) {
    val trimmed = path.trim('/')
    writeFile(projectId, workspaceId, "$trimmed/.gitkeep", "", overwrite = false, machineId = machineId)
}

suspend fun PiWebClient.deleteFile(
    projectId: String,
    workspaceId: String,
    path: String,
    machineId: String = defaultMachineId,
) {
    rawRequest(
        "DELETE",
        "${workspacePrefix(projectId, workspaceId, machineId)}/file?path=${enc(path)}",
    )
}

/** ディレクトリ削除。recursive=false は空ディレクトリのみ。 */
suspend fun PiWebClient.deleteDirectory(
    projectId: String,
    workspaceId: String,
    path: String,
    recursive: Boolean = false,
    machineId: String = defaultMachineId,
) {
    val suffix = if (recursive) "&recursive=true" else ""
    rawRequest(
        "DELETE",
        "${workspacePrefix(projectId, workspaceId, machineId)}/directory?path=${enc(path)}$suffix",
    )
}

/** ファイルの移動・リネーム。overwrite 既定 false（上流の安全側既定）。 */
suspend fun PiWebClient.moveFile(
    projectId: String,
    workspaceId: String,
    fromPath: String,
    toPath: String,
    overwrite: Boolean = false,
    machineId: String = defaultMachineId,
) {
    val suffix = if (overwrite) "&overwrite=true" else ""
    rawRequest(
        "POST",
        "${workspacePrefix(projectId, workspaceId, machineId)}/file/move" +
            "?fromPath=${enc(fromPath)}&toPath=${enc(toPath)}$suffix",
    )
}

suspend fun PiWebClient.moveDirectory(
    projectId: String,
    workspaceId: String,
    fromPath: String,
    toPath: String,
    machineId: String = defaultMachineId,
) {
    rawRequest(
        "POST",
        "${workspacePrefix(projectId, workspaceId, machineId)}/directory/move" +
            "?fromPath=${enc(fromPath)}&toPath=${enc(toPath)}",
    )
}
