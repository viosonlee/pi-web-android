package org.viosonlee.piweb.api

import org.json.JSONObject
import java.net.URLEncoder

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
): FileTree {
    val root = JSONObject(
        rawRequest(
            "GET",
            "${workspacePrefix(projectId, workspaceId, machineId)}/tree?path=${enc(path)}&metadata=full",
        ),
    )
    val array = root.optJSONArray("entries")
    val entries = if (array == null) {
        emptyList()
    } else {
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            FileEntry(
                name = o.optString("name"),
                path = o.optString("path"),
                type = o.optString("type", "file"),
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
): FileContent {
    val o = JSONObject(
        rawRequest(
            "GET",
            "${workspacePrefix(projectId, workspaceId, machineId)}/file?path=${enc(path)}",
        ),
    )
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
