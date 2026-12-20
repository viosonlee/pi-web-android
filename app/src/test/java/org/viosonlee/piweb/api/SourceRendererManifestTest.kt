package org.viosonlee.piweb.api

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.SourceRenderer.HIGHLIGHT
import org.viosonlee.piweb.api.SourceRenderer.MERMAID
import org.viosonlee.piweb.api.SourceRendererEligibility.Eligible
import org.viosonlee.piweb.api.SourceRendererEligibility.RawOnly
import org.viosonlee.piweb.api.SourceRendererOrigin.GATEWAY
import org.viosonlee.piweb.api.SourceRendererOrigin.SELECTED_MACHINE
import org.viosonlee.piweb.api.SourceRendererUnavailable.NOT_PUBLISHED
import org.viosonlee.piweb.api.SourceRendererUnavailable.UNSUPPORTED_COMPOSITION
import org.viosonlee.piweb.api.SourceRendererUnavailable.UNVERIFIED_MANIFEST

class SourceRendererManifestTest {
    @Test fun localUsesOnlyTheKnownBundledBrowserOnlyDeclarations() {
        val local = manifest("local", plugin("code-highlight"), plugin("anything"))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(HIGHLIGHT, "local", local))
        assertEquals(RawOnly(NOT_PUBLISHED), resolveSourceRenderer(MERMAID, "local", local))

        val custom = manifest("local", plugin("mermaid", bundled = false))
        assertEquals(RawOnly(UNSUPPORTED_COMPOSITION), resolveSourceRenderer(MERMAID, "local", custom))
        val paired = manifest("local", plugin("mermaid").put("backendRevision", "r1"))
        assertEquals(RawOnly(UNSUPPORTED_COMPOSITION), resolveSourceRenderer(MERMAID, "local", paired))
    }

    @Test fun portableGatewayIsInheritedAndWinsOverPortableDuplicate() {
        val local = manifest("local", plugin("mermaid"))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(MERMAID, "far", local, manifest("far")))
        val duplicate = manifest("far", plugin("mermaid", bundled = false))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(MERMAID, "far", local, duplicate))
    }

    @Test fun machineSpecificRemoteShadowsEvenWhenCompositionIsNotBundled() {
        val local = manifest("local", plugin("code-highlight"))
        val shadow = manifest("far", plugin("code-highlight", specific = true, bundled = false))
        assertEquals(RawOnly(UNSUPPORTED_COMPOSITION), resolveSourceRenderer(HIGHLIGHT, "far", local, shadow))
        val supported = manifest("far", plugin("code-highlight", specific = true))
        assertEquals(Eligible(SELECTED_MACHINE), resolveSourceRenderer(HIGHLIGHT, "far", local, supported))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(HIGHLIGHT, "local", local, supported))
    }

    @Test fun gatewayMachineSpecificIsLocalOnlyAndRemoteOnlyPortableCanBeSelected() {
        val localOnly = manifest("local", plugin("mermaid", specific = true))
        val remote = manifest("far", plugin("mermaid"))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(MERMAID, "local", localOnly))
        assertEquals(RawOnly(NOT_PUBLISHED), resolveSourceRenderer(MERMAID, "far", localOnly, manifest("far")))
        assertEquals(Eligible(SELECTED_MACHINE), resolveSourceRenderer(MERMAID, "far", localOnly, remote))
        assertEquals(Eligible(SELECTED_MACHINE), resolveSourceRenderer(MERMAID, "far", manifest("local"), remote))
    }

    @Test fun wrongMachineMissingManifestAndUnknownGatewayRemainRaw() {
        val local = manifest("local", plugin("code-highlight"))
        val remote = manifest("far", plugin("code-highlight"))
        assertEquals(RawOnly(UNVERIFIED_MANIFEST), resolveSourceRenderer(HIGHLIGHT, "far", local))
        assertEquals(RawOnly(UNVERIFIED_MANIFEST), resolveSourceRenderer(HIGHLIGHT, "new", local, remote))
        assertEquals(RawOnly(UNVERIFIED_MANIFEST), resolveSourceRenderer(HIGHLIGHT, "far", null, remote))
        assertEquals(RawOnly(UNVERIFIED_MANIFEST), resolveSourceRenderer(HIGHLIGHT, "local", remote))
    }

    @Test fun acceptsOnlyV2AndCompatibleTerminalMetadataForRequiredMode() {
        val terminal = plugin("pi-web.terminal", specific = true).put("backendRevision", "r")
            .put("pairedRequestVersion", 1).put("pairedChannelVersion", 1)
        val known = plugin("mermaid")
        val valid = root(terminal, known).put("terminalMode", "required")
        assertEquals(SourceRendererTerminalMode.REQUIRED, parseSourceRendererManifest("local", valid)?.terminalMode)
        val invalid = listOf(
            root(known).put("terminalMode", "required"),
            root(known, terminal).put("terminalMode", "required"),
            root(terminal).put("terminalMode", "recovery-disabled"),
            root(plugin("pi-web.terminal", specific = true)).put("terminalMode", "required"),
            root(known).put("lifecycleVersion", 3),
            root(known).put("lifecycleVersion", "2"),
            root(known).put("terminalMode", "unknown"),
        )
        invalid.forEach { assertNull(parseSourceRendererManifest("local", it)) }
    }

    @Test fun rejectsDuplicatesMalformedDeclarationsAndUnexpectedBackendVersionTypes() {
        listOf(
            root(plugin("mermaid"), plugin("mermaid", specific = true)),
            root(plugin("mermaid").put("machineSpecific", "true")),
            root(plugin("mermaid").put("machineSpecific", JSONObject.NULL)),
            root(plugin("mermaid").put("pairedRequestVersion", 1)),
            root(plugin("mermaid").put("backendRevision", "r1").put("pairedRequestVersion", "1")),
            root(plugin("../mermaid")),
            root().put("plugins", JSONArray().put(12)),
        ).forEach { assertNull(parseSourceRendererManifest("local", it)) }
    }

    @Test fun malformedReservedIdsInvalidateTheEntireManifestBeforeResolvingBuiltInAdapters() {
        val known = plugin("mermaid")
        for (bad in listOf(plugin("core"), plugin("themes"), plugin("machine.fixture"),
            plugin("pi-web", bundled = false), plugin("pi-web.fixture", bundled = false),
            plugin("pi-web.fixture").put("scope", "global"))) {
            val invalid = parseSourceRendererManifest("local", root(known, bad))
            assertNull(bad.toString(), invalid)
            assertEquals(bad.toString(), RawOnly(UNVERIFIED_MANIFEST), resolveSourceRenderer(MERMAID, "local", invalid))
        }
        val valid = manifest("local", known, plugin("pi-web"), plugin("pi-web.fixture"),
            plugin("machine-catalog", bundled = false))
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(MERMAID, "local", valid))
    }

    @Test fun inspectsOnlyDeclarationMetadataAndDoesNotUseCatalogEnabledFlag() {
        val absentFlag = plugin("mermaid").apply { remove("machineSpecific") }
        val withOpaqueField = JSONObject(absentFlag.toString())
            .put("module", "/unused/different-reference.js")
            .put("enabled", false)
        val local = manifest("local", withOpaqueField)
        assertEquals(manifest("local", absentFlag), local)
        // A disabled browser-only plugin in the actual upstream manifest is omitted, not a disabled row.
        assertEquals(Eligible(GATEWAY), resolveSourceRenderer(MERMAID, "local", local))
        assertEquals(RawOnly(NOT_PUBLISHED), resolveSourceRenderer(MERMAID, "local", manifest("local")))
    }

    @Test fun requiresOpaqueModuleStringOnEveryDeclarationWithoutUsingItsValue() {
        for (value in listOf(null, JSONObject.NULL, "", JSONObject(), 1, true)) {
            val damaged = plugin("other").apply { put("module", value) }
            assertNull(parseSourceRendererManifest("local", root(plugin("code-highlight"), damaged)))
            val damagedRenderer = plugin("code-highlight").apply { put("module", value) }
            assertNull(parseSourceRendererManifest("local", root(damagedRenderer)))
        }
    }

    private fun manifest(machine: String, vararg rows: JSONObject): SourceRendererManifest =
        checkNotNull(parseSourceRendererManifest(machine, root(*rows)))

    private fun root(vararg rows: JSONObject) = JSONObject()
        .put("lifecycleVersion", 2)
        .put("terminalMode", "recovery-disabled")
        .put("plugins", JSONArray(rows.toList()))

    private fun plugin(id: String, specific: Boolean = false, bundled: Boolean = true): JSONObject =
        JSONObject().put("id", id).put("machineSpecific", specific).put("module", "/unused.js")
            .put("source", if (bundled) "bundled" else "local").put("scope", if (bundled) "bundled" else "local")
}
