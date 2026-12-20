package org.viosonlee.piweb.ui

import java.net.URI

internal enum class OfflineMermaidAsset(
    val route: String, val packagedName: String, val mime: String, val compressed: Boolean = false,
) {
    Host("/root/index.html", "index.html", "text/html"),
    Frame("/root/frame.html", "frame.html", "text/html"),
    Script("/root/host.js", "host.js", "application/javascript"),
    Styles("/root/host.css", "host.css", "text/css"),
    Engine("/root/engine/mermaid-engine.js", "mermaid-engine.js.pack", "application/javascript", true),
}

internal const val OFFLINE_MERMAID_ORIGIN = "https://offline-diagram.invalid"
internal val offlineMermaidHostUrl = OFFLINE_MERMAID_ORIGIN + OfflineMermaidAsset.Host.route

/** Only app-packaged resources; every other request must be denied rather than delegated to WebView. */
internal fun offlineMermaidAssetFor(method: String, text: String, mainFrame: Boolean): OfflineMermaidAsset? {
    if (method != "GET" || text.length > 256 || text.any(Char::isISOControl)) return null
    val request = runCatching { URI(text) }.getOrNull() ?: return null
    if (request.scheme != "https" || request.host != "offline-diagram.invalid" ||
        request.port !in listOf(-1, 443) || request.rawUserInfo != null ||
        request.rawQuery != null || request.rawFragment != null) return null
    return OfflineMermaidAsset.entries.singleOrNull {
        it.route == request.rawPath && (!mainFrame || it == OfflineMermaidAsset.Host)
    }
}

internal fun OfflineMermaidAsset.offlineResponseHeaders(): Map<String, String> = buildMap {
    put("X-Content-Type-Options", "nosniff")
    put("Referrer-Policy", "no-referrer")
    put("Cache-Control", "no-store")
    when (this@offlineResponseHeaders) {
        OfflineMermaidAsset.Host -> put("Content-Security-Policy",
            "default-src 'none'; script-src 'self'; style-src 'self'; frame-src $OFFLINE_MERMAID_ORIGIN; " +
                "img-src data:; connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-ancestors 'none'")
        OfflineMermaidAsset.Frame -> put("Content-Security-Policy",
            "default-src 'none'; script-src $OFFLINE_MERMAID_ORIGIN; style-src 'unsafe-inline'; img-src data:; " +
                "connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-src 'none'; " +
                "frame-ancestors $OFFLINE_MERMAID_ORIGIN")
        else -> Unit
    }
}
