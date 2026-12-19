package org.viosonlee.piweb.api

import java.text.Collator

internal enum class GitChangeView { LIST, TREE }

internal sealed interface GitChangeRow {
    val label: String
    val depth: Int
    val key: String

    data class Directory(
        val path: String,
        override val label: String,
        override val depth: Int,
        val submodule: Boolean,
    ) : GitChangeRow {
        override val key: String get() = "directory:$path"
    }

    data class File(
        override val label: String,
        override val depth: Int,
        val change: WorkspaceGitFile,
        val sourceIndex: Int,
    ) : GitChangeRow {
        override val key: String get() = "change:$sourceIndex"
    }
}

/** 展開状態とは独立の先行順モデル。差異の入力は常に元のステータス行を使う。 */
internal data class GitChangeHierarchy(val rows: List<GitChangeRow>) {
    val expandablePaths = rows.filterIsInstance<GitChangeRow.Directory>().map { it.path }

    fun visibleRows(expanded: Set<String>): List<GitChangeRow> {
        var hiddenBelow: Int? = null
        return rows.filter { row ->
            val hiddenParent = hiddenBelow
            if (hiddenParent != null && row.depth > hiddenParent) return@filter false
            hiddenBelow = if (row is GitChangeRow.Directory && row.path !in expanded) row.depth else null
            true
        }
    }
}

private class GitDirectory(val path: String, val depth: Int) {
    val label: String get() = path.substringAfterLast('/')
    var submodule = false
    val directories = linkedMapOf<String, GitDirectory>()
    val pointers = mutableListOf<GitChangeRow.File>()
    val files = mutableListOf<GitChangeRow.File>()
}

internal fun buildGitChangeHierarchy(
    files: List<WorkspaceGitFile>,
    submodules: List<String>,
    view: GitChangeView,
): GitChangeHierarchy {
    val roots = submodules.filter(String::isNotEmpty).distinct()
    val collator = Collator.getInstance()
    val directoriesByLabel = Comparator<GitDirectory> { a, b -> collator.compare(a.label, b.label) }
    val filesByLabel = Comparator<GitChangeRow.File> { a, b -> collator.compare(a.label, b.label) }

    if (view == GitChangeView.LIST) {
        val grouped = roots.associateWith { path -> GitDirectory(path, depth = 0).apply { submodule = true } }
        val flat = mutableListOf<GitChangeRow.File>()
        for ((index, file) in files.withIndex()) {
            val pointerGroup = grouped[file.path]
            if (pointerGroup != null) {
                pointerGroup.pointers += GitChangeRow.File(pointerLabel(file), 1, file, index)
                continue
            }
            // 最も内側のサブモジュールを選び、他のパスや区切り文字は書き換えない。
            val owner = roots.filter { root -> file.path.startsWith("$root/") }.maxByOrNull(String::length)
            if (owner == null) flat += GitChangeRow.File(file.path, 0, file, index)
            else grouped.getValue(owner).files += GitChangeRow.File(file.path.substring(owner.length + 1), 1, file, index)
        }
        return GitChangeHierarchy(buildList {
            for (group in grouped.values.sortedWith(directoriesByLabel)) {
                add(GitChangeRow.Directory(group.path, group.label, 0, submodule = true))
                addAll(group.pointers)
                addAll(group.files.sortedWith(filesByLabel))
            }
            addAll(flat)
        })
    }

    val root = GitDirectory("", -1)
    fun ensureDirectory(path: String): GitDirectory {
        var parent = root
        for (segment in path.split('/').filter(String::isNotEmpty)) {
            parent = parent.directories.getOrPut(segment) {
                GitDirectory(if (parent.path.isEmpty()) segment else "${parent.path}/$segment", parent.depth + 1)
            }
        }
        return parent
    }
    val submoduleSet = roots.toSet()
    for (path in roots) ensureDirectory(path).submodule = true
    for ((index, file) in files.withIndex()) {
        if (file.path in submoduleSet) {
            val directory = ensureDirectory(file.path)
            directory.pointers += GitChangeRow.File(pointerLabel(file), directory.depth + 1, file, index)
        } else {
            val pieces = file.path.split('/').filter(String::isNotEmpty)
            val directory = ensureDirectory(pieces.dropLast(1).joinToString("/"))
            directory.files += GitChangeRow.File(pieces.lastOrNull() ?: file.path, directory.depth + 1, file, index)
        }
    }

    // パスが深くても、アプリ側の再帰呼び出しでスタックを消費しない。
    return GitChangeHierarchy(buildList {
        val pending = ArrayDeque<Any>()
        pending += root
        while (pending.isNotEmpty()) {
            when (val entry = pending.removeLast()) {
                is GitChangeRow.File -> add(entry)
                is GitDirectory -> {
                    if (entry !== root) add(GitChangeRow.Directory(entry.path, entry.label, entry.depth, entry.submodule))
                    for (file in entry.files.sortedWith(filesByLabel).asReversed()) pending += file
                    for (dir in entry.directories.values.sortedWith(directoriesByLabel).asReversed()) pending += dir
                    for (pointer in entry.pointers.asReversed()) pending += pointer
                }
            }
        }
    })
}

private fun pointerLabel(file: WorkspaceGitFile): String =
    if (file.submoduleFrom != null && file.submoduleTo != null) "${file.submoduleFrom} → ${file.submoduleTo}" else "提交指针"
