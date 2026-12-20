package org.viosonlee.piweb.api

import org.json.JSONObject

/** Read-only workspace kind from the current machine's workspace listing. Never a removal permission. */
sealed interface WorkspaceProviderIdentity {
    data object Folder : WorkspaceProviderIdentity
    data object Unverified : WorkspaceProviderIdentity
    data class Plugin(val id: String) : WorkspaceProviderIdentity
}

private val providerId = Regex("[a-z][a-z0-9.-]*")

internal fun parseWorkspaceProviderIdentity(workspace: JSONObject): WorkspaceProviderIdentity {
    if (!workspace.has("provider")) return WorkspaceProviderIdentity.Folder
    val provider = workspace.optJSONObject("provider") ?: return WorkspaceProviderIdentity.Unverified
    val id = provider.opt("pluginId") as? String ?: return WorkspaceProviderIdentity.Unverified
    val capabilities = provider.optJSONObject("capabilities") ?: return WorkspaceProviderIdentity.Unverified
    if (capabilities.opt("remove") !is Boolean) return WorkspaceProviderIdentity.Unverified
    if (provider.has("metadata") && provider.optJSONObject("metadata") == null)
        return WorkspaceProviderIdentity.Unverified
    if (id.length !in 1..128 || !providerId.matches(id)) return WorkspaceProviderIdentity.Unverified
    return WorkspaceProviderIdentity.Plugin(id)
}


/** Check the raw identity before the legacy list parser coerces types or fills defaults. */
internal fun hasVerifiedWorkspaceInfoIdentity(row: JSONObject, projectId: String): Boolean =
    projectId.isNotBlank() && row.opt("projectId") == projectId &&
        (row.opt("id") as? String)?.isNotBlank() == true &&
        (row.opt("path") as? String)?.isNotBlank() == true &&
        row.opt("label") is String && row.opt("isMain") is Boolean
