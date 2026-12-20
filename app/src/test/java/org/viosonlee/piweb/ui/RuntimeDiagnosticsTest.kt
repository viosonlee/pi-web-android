package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.ComponentStatusInfo
import org.viosonlee.piweb.api.ServerInstallKind
import org.viosonlee.piweb.api.ServerStatusInfo

class RuntimeDiagnosticsTest {
    private val version = ComponentStatusInfo("web", "sample", "1.202612.4", "1.202612.5",
        "0.50.0", true, true, null, ServerInstallKind.DOCKER_DEV)
    private val response = ServerStatusInfo("@jmfederico/pi-web", "2026-12-20T03:00:00Z", version,
        version.copy(component = "sessiond", piVersion = "0.49.0", available = true, stale = false), "1.202612.5",
        true, null, emptyList(), "2026-12-20T03:01:02Z")

    @Test fun reportsIndependentComponentsAndVersionDrift() {
        val summary = runtimeDiagnosticsSummary(response, remote = true)
        assertTrue(summary.contains("@jmfederico/pi-web"))
        assertTrue(summary.contains("目标：远程机器"))
        assertTrue(summary.contains("需要重启；Docker（开发）"))
        assertTrue(summary.contains("正常；Docker（开发）"))
        assertTrue(summary.contains("使用不同的 Pi 版本"))
        assertTrue(summary.contains("有更新 · 1.202612.5 · 2026-12-20T03:01:02Z"))
    }

    @Test fun hidesPiVersionDriftWhenDaemonCannotRunAndDoesNotCopyUnrecognizedPackageMetadata() {
        val unavailable = response.copy(
            sessiond = response.sessiond?.copy(available = false),
            packageName = "node.example.invalid",
        )
        val summary = runtimeDiagnosticsSummary(unavailable, remote = false)
        assertFalse(hasKnownPiVersionDrift(unavailable))
        assertTrue(summary.contains("不可用；Docker（开发）"))
        assertFalse(summary.contains("使用不同的 Pi 版本"))
        assertFalse(summary.contains("node.example.invalid"))
        assertTrue(summary.contains("软件包：未知"))
    }

    @Test fun distinguishesUnavailableSkippedFailedAndCurrent() {
        assertTrue(runtimeDiagnosticsSummary(null, false).contains("状态：不可用"))
        assertEquals("检查失败", serverReleaseLabel(response.copy(updateAvailable = false, releaseError = "fixture")))
        assertEquals("未检查", serverReleaseLabel(response.copy(updateAvailable = false, releaseSkipped = true)))
        assertEquals("最新", serverReleaseLabel(response.copy(updateAvailable = false)))
        assertEquals("未知", serverReleaseLabel(response.copy(updateAvailable = false, latestVersion = null, releaseCheckedAt = null)))
    }

    @Test fun sampleRawTransportDataNeverEntersCompactSharedText() {
        val noisy = response.copy(
            packageName = "https://user:fixture@server.invalid",
            releaseError = "Authorization: fixture",
            latestVersion = "sample-token-looking-metadata",
            generatedAt = "/home/test/private-file",
            web = version.copy(runtimeVersion = "fixture\nInjected field", error = "Cookie: fixture"),
            messages = listOf(Triple("warning", "fixture", "internal raw payload")),
        )
        val summary = runtimeDiagnosticsSummary(noisy, remote = false)
        for (value in listOf("fixture", "Injected", "Authorization", "private-file", "Cookie", "internal",
            "server.invalid", "sample-token-looking-metadata")) assertFalse(value, summary.contains(value))
        assertTrue(summary.contains("目标：本机"))
        assertTrue(summary.contains("软件包：未知"))
    }
}
