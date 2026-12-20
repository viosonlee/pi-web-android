package org.viosonlee.piweb.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.SessionInfo
import org.viosonlee.piweb.api.Workspace

internal sealed interface MachineNavigationVerification {
    data object Missing : MachineNavigationVerification
    data class Verified(
        val project: Project,
        val workspace: Workspace,
        val landing: NavigationLanding,
        val session: SessionInfo? = null,
        val terminalId: String? = null,
        val files: RememberedFileLocation? = null,
        val git: RememberedGitChange? = null,
    ) : MachineNavigationVerification
}

/** A saved ID declares where to look, never what the renderer can access. */
internal suspend fun PiWebClient.verifyMachineNavigation(
    hint: MachineNavigationSelection,
): MachineNavigationVerification {
    if (!hint.valid || hint.machine != defaultMachineId) return MachineNavigationVerification.Missing
    val project = projects().singleOrNull { it.id == hint.project } ?: return MachineNavigationVerification.Missing
    currentCoroutineContext().ensureActive()
    val workspace = workspaces(project.id, requireIdentity = true).singleOrNull {
        it.id == hint.workspace && it.projectId == project.id && it.path.isNotBlank()
    } ?: return MachineNavigationVerification.Missing
    currentCoroutineContext().ensureActive()
    if (hint.landing != NavigationLanding.Chat) {
        return MachineNavigationVerification.Verified(project, workspace, hint.landing, terminalId = hint.terminal, files = hint.files, git = hint.git)
    }
    val session = sessions(workspace.path).singleOrNull {
        it.id == hint.session && it.cwd == workspace.path
    }
    currentCoroutineContext().ensureActive()
    return if (session == null) {
        MachineNavigationVerification.Verified(project, workspace, NavigationLanding.Sessions)
    } else MachineNavigationVerification.Verified(project, workspace, NavigationLanding.Chat, session)
}
