package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.GitState
import org.viosonlee.piweb.api.WorkspaceGitFile
import org.viosonlee.piweb.api.WorkspaceGitStatus

class RememberedGitDiffTest {
    private fun row(path: String, old: String? = null, staged: Boolean = false) =
        WorkspaceGitFile(path, old, if (staged) GitState.MODIFIED else GitState.UNMODIFIED,
            if (staged) GitState.UNMODIFIED else GitState.MODIFIED, null, null)
    private fun status(vararg rows: WorkspaceGitFile, repo: Boolean = true) =
        WorkspaceGitStatus(repo, "main", null, null, null, rows.toList(), emptyList())

    @Test fun onlyAnExactCurrentlyListedDiffIsRestored() {
        val file = row("docs/報告 #1.md")
        val chosen = status(file).restoreRememberedGitChange(RememberedGitChange(file.path))
        assertSame(file, chosen)
        assertFalse(checkNotNull(chosen).defaultStagedDiff())
        assertNull(status(file).restoreRememberedGitChange(RememberedGitChange("docs/報告 #1.MD")))
        assertNull(status(row("docs/renamed.md", file.path)).restoreRememberedGitChange(RememberedGitChange(file.path)))
        assertNull(status(file, repo = false).restoreRememberedGitChange(RememberedGitChange(file.path)))
    }

    @Test fun removedOrAmbiguousRowsNeverProduceADiffRequest() {
        val file = row("a/staged.md", staged = true)
        val hint = RememberedGitChange(file.path)
        assertTrue(file.defaultStagedDiff())
        assertNull(status().restoreRememberedGitChange(hint))
        assertNull(status(file, file.copy(index = GitState.RENAMED)).restoreRememberedGitChange(hint))
        assertNull(status(row("../outside")).restoreRememberedGitChange(RememberedGitChange("../outside")))
    }
}
