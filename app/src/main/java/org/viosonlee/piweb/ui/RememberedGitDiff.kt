package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.GitState
import org.viosonlee.piweb.api.WorkspaceGitFile
import org.viosonlee.piweb.api.WorkspaceGitStatus

internal fun validRememberedGitPath(path: String): Boolean =
    path.isNotBlank() && path.length <= 2048 && Charsets.UTF_8.newEncoder().canEncode(path) &&
        !path.any { it.isISOControl() || it == '\\' } && path.split('/').all {
            it.isNotEmpty() && it != "." && it != ".."
        }

internal data class RememberedGitChange(val path: String)

internal fun WorkspaceGitStatus.restoreRememberedGitChange(hint: RememberedGitChange): WorkspaceGitFile? {
    if (!isRepository || !validRememberedGitPath(hint.path)) return null
    return files.singleOrNull { it.path == hint.path }
}

internal fun WorkspaceGitFile.defaultStagedDiff(): Boolean =
    workingTree == GitState.UNMODIFIED && index != GitState.UNMODIFIED
