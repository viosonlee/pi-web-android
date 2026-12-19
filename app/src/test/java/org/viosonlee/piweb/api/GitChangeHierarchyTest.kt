package org.viosonlee.piweb.api

import org.junit.Assert.*
import org.junit.Test

class GitChangeHierarchyTest {
    private fun file(path: String, oldPath: String? = null) =
        WorkspaceGitFile(path, oldPath, GitState.ADDED, GitState.RENAMED, null, null)

    @Test fun groupedTreeKeepsPointerFirstAndRetainsExactPathsAndStatus() {
        val pointer = WorkspaceGitFile("vendor/ext", null, GitState.MODIFIED, GitState.UNMODIFIED, "aaa", "bbb")
        val inner = file("vendor/ext/src/new name.kt", "vendor/ext/src/old name.kt")
        val direct = file("vendor/ext/tracked.txt")
        val top = file("README.md")
        val tree = buildGitChangeHierarchy(listOf(top, inner, direct, pointer), listOf("vendor/ext"), GitChangeView.TREE)
        assertEquals(listOf("vendor", "vendor/ext", "vendor/ext/src"), tree.expandablePaths)
        assertEquals(listOf("vendor", "README.md"), tree.visibleRows(emptySet()).map { it.label })
        assertEquals(listOf("vendor", "ext", "README.md"), tree.visibleRows(setOf("vendor")).map { it.label })
        val rows = tree.visibleRows(tree.expandablePaths.toSet())
        assertEquals(listOf("vendor", "ext", "aaa → bbb", "src", "new name.kt", "tracked.txt", "README.md"),
            rows.map { it.label })
        val pointerRow = rows[2] as GitChangeRow.File
        val childRow = rows[4] as GitChangeRow.File
        assertSame(pointer, pointerRow.change)
        assertSame(inner, childRow.change)
        assertEquals("vendor/ext/src/old name.kt", childRow.change.oldPath)
        assertEquals(GitState.RENAMED, childRow.change.workingTree)
        assertNotEquals(rows[1].key, pointerRow.key)
        assertTrue((rows[1] as GitChangeRow.Directory).submodule)
    }

    @Test fun listFlattensSubmodulesAndLeavesOuterFilesInServerOrder() {
        val pointer = file("ext")
        val nested = file("ext/dep/src/x")
        val outer = file("ext/a/x")
        val similarlyNamed = file("external/readme")
        val z = file("z")
        val first = file("a")
        val list = buildGitChangeHierarchy(listOf(z, nested, pointer, similarlyNamed, outer, first),
            listOf("ext", "ext/dep"), GitChangeView.LIST)
        assertEquals(listOf("ext/dep", "ext"), list.expandablePaths)
        assertEquals(listOf("dep", "ext", "z", "external/readme", "a"), list.visibleRows(emptySet()).map { it.label })
        assertEquals(listOf("dep", "src/x", "ext", "提交指针", "a/x", "z", "external/readme", "a"),
            list.visibleRows(list.expandablePaths.toSet()).map { it.label })
        assertSame(nested, (list.visibleRows(setOf("ext/dep"))[1] as GitChangeRow.File).change)
    }

    @Test fun dirtySubmoduleHasNoFakePointerAndCollapseHidesDeepChildren() {
        val files = listOf(file("ext/src/inside"), file("file\\name"))
        val tree = buildGitChangeHierarchy(files, listOf("ext"), GitChangeView.TREE)
        assertEquals(listOf("ext", "file\\name"), tree.visibleRows(setOf("ext/src")).map { it.label })
        assertEquals(listOf("ext", "src", "inside", "file\\name"), tree.visibleRows(setOf("ext", "ext/src")).map { it.label })
        assertEquals(2, tree.rows.filterIsInstance<GitChangeRow.File>().size)
    }
}
