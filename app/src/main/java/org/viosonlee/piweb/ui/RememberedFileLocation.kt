package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.FileEntry
import org.viosonlee.piweb.api.FileTree

internal data class RememberedFileLocation(val directory: String, val preview: String? = null)

internal fun rememberedFileLocation(directory: String, preview: String?): RememberedFileLocation? {
    if (directory.isNotEmpty() && !usableWorkspaceRelativePath(directory)) return null
    if (preview != null && (!usableWorkspaceRelativePath(preview) || preview.substringBeforeLast('/', "") != directory)) return null
    return RememberedFileLocation(directory, preview)
}

/** A saved name does not cause an arbitrary read: wait for the exact current authorized directory listing. */
internal fun RememberedFileLocation.regularFileForRestore(currentTree: FileTree): FileEntry? {
    val requested = preview ?: return null
    if (rememberedFileLocation(directory, requested) == null || currentTree.path != directory) return null
    val rows = currentTree.entries.filter { it.path == requested }
    return rows.singleOrNull()?.takeIf { it.type == "file" }
}

private fun usableWorkspaceRelativePath(value: String): Boolean {
    if (value.isBlank() || value.length > 2048 || value.any { it.isISOControl() || it == '\\' } ||
        !Charsets.UTF_8.newEncoder().canEncode(value)) return false
    return value.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
}
