package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.FileEntry
import org.viosonlee.piweb.api.FileTree

class RememberedFileLocationTest {
    private fun file(path: String, type: String = "file") =
        FileEntry(path.substringAfterLast('/'), path, type, 7, null)

    @Test fun preservesLiteralWorkspaceNamesWithoutNormalizingOrGuessing() {
        val location = checkNotNull(rememberedFileLocation("資料/ A ", "資料/ A /メモ #1.md"))
        val exact = file("資料/ A /メモ #1.md")
        assertEquals(exact, location.regularFileForRestore(FileTree("資料/ A ", listOf(exact), false)))
        assertNull(location.regularFileForRestore(FileTree("資料/ A", listOf(exact), false)))
        assertNull(location.regularFileForRestore(FileTree("資料/ A ", listOf(file("資料/ A /メモ #1.MD")), false)))
    }

    @Test fun ignoresAmbiguousOrNoLongerRegularRowsEvenWhenTheNameMatches() {
        val location = checkNotNull(rememberedFileLocation("", "root.md"))
        val exact = file("root.md")
        assertNull(location.regularFileForRestore(FileTree("", listOf(exact, exact.copy(type = "symlink")), false)))
        assertNull(location.regularFileForRestore(FileTree("", listOf(exact.copy(type = "symlink")), false)))
        assertNull(location.regularFileForRestore(FileTree("", listOf(), true)))
    }

    @Test fun rejectsMalformedOrOutOfScopeHints() {
        for (invalid in listOf("../note.md", "/note.md", "a//note.md", "a/./note.md", "a\\note.md", "a/\u0000.md")) {
            assertNull(invalid, rememberedFileLocation("", invalid))
        }
        assertNull(rememberedFileLocation("dir", "other/note.md"))
        assertEquals(RememberedFileLocation("dir"), rememberedFileLocation("dir", null))
    }
}
