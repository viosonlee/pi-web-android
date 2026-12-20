package org.viosonlee.piweb.api

import org.json.JSONObject

/** Allowlist of renderer adapters that may be packaged by Android; not arbitrary plugin IDs. */
internal enum class SourceRenderer(val pluginId: String) {
    HIGHLIGHT("code-highlight"),
    MERMAID("mermaid"),
}

internal enum class SourceRendererTerminalMode { REQUIRED, RECOVERY_DISABLED }

internal data class SourceRendererDeclaration(
    val machineSpecific: Boolean,
    val bundledBrowserOnly: Boolean,
)

/** Metadata only: never carries module URLs, asset entry points or runtime credentials. */
internal data class SourceRendererManifest(
    val machineId: String,
    val terminalMode: SourceRendererTerminalMode,
    val declarations: Map<SourceRenderer, SourceRendererDeclaration>,
)

internal enum class SourceRendererOrigin { GATEWAY, SELECTED_MACHINE }
internal enum class SourceRendererUnavailable { UNVERIFIED_MANIFEST, NOT_PUBLISHED, UNSUPPORTED_COMPOSITION }

internal sealed interface SourceRendererEligibility {
    /** The published metadata permits a built-in adapter; it does not assert that the adapter is installed or running. */
    data class Eligible(val origin: SourceRendererOrigin) : SourceRendererEligibility
    data class RawOnly(val reason: SourceRendererUnavailable) : SourceRendererEligibility
}

private const val TERMINAL_PLUGIN_ID = "pi-web.terminal"
private const val LIFECYCLE_VERSION = 2
private val pluginIdPattern = Regex("[a-z][a-z0-9.-]*")

/**
 * Check the v2 declaration shape without interpreting or storing module references.
 * Normal mode requires the same Terminal declaration shape as Web, but cannot
 * establish Web's browser activation; this parser never opens Terminal.
 */
internal fun parseSourceRendererManifest(machineId: String, root: JSONObject): SourceRendererManifest? {
    if (machineId.isBlank() || !root.hasNumber("lifecycleVersion", LIFECYCLE_VERSION)) return null
    val mode = when (root.opt("terminalMode")) {
        "required" -> SourceRendererTerminalMode.REQUIRED
        "recovery-disabled" -> SourceRendererTerminalMode.RECOVERY_DISABLED
        else -> return null
    }
    val plugins = root.optJSONArray("plugins") ?: return null
    val seen = HashSet<String>()
    val declarations = mutableMapOf<SourceRenderer, SourceRendererDeclaration>()
    var compatibleTerminal = false
    for (i in 0 until plugins.length()) {
        val row = plugins.optJSONObject(i) ?: return null
        val id = row.opt("id") as? String ?: return null
        // Web rejects the whole manifest if any declaration omits this required field.
        if ((row.opt("module") as? String).isNullOrEmpty()) return null
        if (!pluginIdPattern.matches(id) || !seen.add(id)) return null
        val machineSpecific = if (row.has("machineSpecific")) row.opt("machineSpecific") as? Boolean ?: return null else false
        val bundled = row.opt("source") == "bundled" && row.opt("scope") == "bundled"
        // Upstream reserves all core/runtime-owned IDs; only the official bundled namespace has an exception.
        val upstreamBundledId = id == "pi-web" || id.startsWith("pi-web.")
        val upstreamReservedId = upstreamBundledId || id == "core" || id == "themes" || id.startsWith("machine.")
        if (upstreamReservedId && !(upstreamBundledId && bundled)) return null
        val hasBackend = row.has("backendRevision")
        if (hasBackend) {
            val revision = row.opt("backendRevision") as? String ?: return null
            if (revision.isEmpty() || revision.length > 512) return null
        }
        for (key in listOf("pairedRequestVersion", "pairedChannelVersion", "pairedResourceVersion")) {
            if (row.has(key) && (!hasBackend || !row.hasNumber(key, 1))) return null
        }
        if (id == TERMINAL_PLUGIN_ID) {
            if (mode == SourceRendererTerminalMode.RECOVERY_DISABLED) return null
            compatibleTerminal = i == 0 && bundled && machineSpecific && hasBackend &&
                row.hasNumber("pairedRequestVersion", 1) && row.hasNumber("pairedChannelVersion", 1)
        }
        val kind = SourceRenderer.entries.firstOrNull { it.pluginId == id } ?: continue
        declarations[kind] = SourceRendererDeclaration(machineSpecific, bundled && !hasBackend)
    }
    if (mode == SourceRendererTerminalMode.REQUIRED && !compatibleTerminal) return null
    return SourceRendererManifest(machineId, mode, declarations.toMap())
}

private fun JSONObject.hasNumber(key: String, expected: Int): Boolean =
    (opt(key) as? Number)?.toDouble() == expected.toDouble()

/** Resolve one adapter against gateway + selected manifest; a competing unknown composition stays Raw. */
internal fun resolveSourceRenderer(
    kind: SourceRenderer,
    selectedMachineId: String,
    gateway: SourceRendererManifest?,
    selected: SourceRendererManifest? = null,
): SourceRendererEligibility {
    val local = gateway?.takeIf { it.machineId == LOCAL_MACHINE_ID }
        ?: return rawOnly(SourceRendererUnavailable.UNVERIFIED_MANIFEST)
    val gatewayDeclaration = local.declarations[kind]
    if (selectedMachineId == LOCAL_MACHINE_ID) {
        return eligibleDeclaration(gatewayDeclaration, SourceRendererOrigin.GATEWAY)
    }
    val remote = selected?.takeIf { it.machineId == selectedMachineId }
        ?: return rawOnly(SourceRendererUnavailable.UNVERIFIED_MANIFEST)
    val remoteDeclaration = remote.declarations[kind]
    // A declared machine-specific remote wins even if its adapter is unavailable.
    if (remoteDeclaration?.machineSpecific == true) {
        return eligibleDeclaration(remoteDeclaration, SourceRendererOrigin.SELECTED_MACHINE)
    }
    // A portable gateway wins over a portable duplicate and is inherited on omission.
    if (gatewayDeclaration != null && !gatewayDeclaration.machineSpecific) {
        return eligibleDeclaration(gatewayDeclaration, SourceRendererOrigin.GATEWAY)
    }
    return eligibleDeclaration(remoteDeclaration, SourceRendererOrigin.SELECTED_MACHINE)
}

private fun eligibleDeclaration(
    declaration: SourceRendererDeclaration?,
    origin: SourceRendererOrigin,
): SourceRendererEligibility = when {
    declaration == null -> rawOnly(SourceRendererUnavailable.NOT_PUBLISHED)
    !declaration.bundledBrowserOnly -> rawOnly(SourceRendererUnavailable.UNSUPPORTED_COMPOSITION)
    else -> SourceRendererEligibility.Eligible(origin)
}

private fun rawOnly(reason: SourceRendererUnavailable) = SourceRendererEligibility.RawOnly(reason)
