package org.viosonlee.piweb.ui

import org.viosonlee.piweb.api.ComponentStatusInfo
import org.viosonlee.piweb.api.ServerInstallKind
import org.viosonlee.piweb.api.ServerStatusInfo

internal fun serverInstallLabel(kind: ServerInstallKind?): String = when (kind) {
    ServerInstallKind.PI_PACKAGE -> "Pi 包"
    ServerInstallKind.NPM_GLOBAL -> "全局 npm"
    ServerInstallKind.LOCAL -> "本地源码"
    ServerInstallKind.DOCKER -> "Docker"
    ServerInstallKind.DOCKER_DEV -> "Docker（开发）"
    null -> "未知"
}

internal fun serverComponentHealth(component: ComponentStatusInfo): String = when {
    !component.available -> "不可用"
    component.stale -> "需要重启"
    else -> "正常"
}

internal fun serverReleaseLabel(status: ServerStatusInfo): String = when {
    status.releaseError != null -> "检查失败"
    status.updateAvailable -> "有更新"
    status.releaseSkipped -> "未检查"
    status.latestVersion.isNullOrBlank() && status.releaseCheckedAt.isNullOrBlank() -> "未知"
    else -> "最新"
}

internal fun hasKnownPiVersionDrift(status: ServerStatusInfo): Boolean {
    val web = safeVersion(status.web?.piVersion)
    val daemon = safeVersion(status.sessiond?.takeIf { it.available }?.piVersion)
    return web != null && daemon != null && web != daemon
}

private val versionToken = Regex("[vV]?[0-9]+(?:\\.[0-9]+){1,3}(?:[-+][A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*){0,2}")
private fun safeVersion(value: String?): String? = value?.takeIf {
    it.length in 1..120 && versionToken.matches(it)
}
private val publicPackageNames = setOf("@jmfederico/pi-web", "pi-web")
private fun safePackage(value: String): String? = value.takeIf { it in publicPackageNames }
private fun safeTimestamp(value: String?): String? {
    if (value.isNullOrBlank() || value.length > 40) return null
    return runCatching { java.time.Instant.parse(value).toString() }.getOrNull()
}

/** Include typed status, not login details, URL, file paths, or arbitrary server message/error payloads. */
internal fun runtimeDiagnosticsSummary(status: ServerStatusInfo?, remote: Boolean): String = buildString {
    appendLine("PI WEB 诊断摘要")
    appendLine(if (remote) "目标：远程机器" else "目标：本机")
    if (status == null) {
        append("服务器状态：不可用")
        return@buildString
    }
    appendLine("软件包：${safePackage(status.packageName) ?: "未知"}")
    fun appendComponent(label: String, info: ComponentStatusInfo?) {
        if (info == null) {
            appendLine("$label：未知")
            return
        }
        appendLine("$label：运行 ${safeVersion(info.runtimeVersion) ?: "未知"}；安装 ${safeVersion(info.installedVersion) ?: "未知"}；Pi ${safeVersion(info.piVersion) ?: "未知"}；${serverComponentHealth(info)}；${serverInstallLabel(info.installation)}")
    }
    appendComponent("Web", status.web)
    appendComponent("Session daemon", status.sessiond)
    if (hasKnownPiVersionDrift(status)) appendLine("Web 和 Session daemon 使用不同的 Pi 版本")
    append("版本检查：${serverReleaseLabel(status)}")
    if (!status.releaseSkipped) safeVersion(status.latestVersion)?.let { append(" · $it") }
    if (!status.releaseSkipped) safeTimestamp(status.releaseCheckedAt)?.let { append(" · $it") }
    safeTimestamp(status.generatedAt)?.let { append("\n生成时间：$it") }
}
