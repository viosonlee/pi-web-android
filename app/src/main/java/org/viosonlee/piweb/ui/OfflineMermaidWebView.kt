package org.viosonlee.piweb.ui

import android.content.Context
import android.os.Looper
import android.util.Base64
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

internal data class MermaidImageSize(val width: Double, val height: Double)

/** Single-use app-owned preview. It never receives a PiWebClient, a Cookie, or a URL from the server. */
internal class OfflineMermaidWebView(context: Context, private val onRendererFailure: () -> Unit = {}) {
    private val assets = context.applicationContext.assets
    val view = WebView(context)
    @Volatile private var disposed = false
    private var started = false
    private var failed = false
    private var documentReady = false

    init {
        check(Looper.getMainLooper() == Looper.myLooper())
        view.settings.apply {
            javaScriptEnabled = true // Only the four app-packaged host resources and the pinned engine.
            javaScriptCanOpenWindowsAutomatically = false
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
        }
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.isLongClickable = false
        view.setOnLongClickListener { true }
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                if (disposed) return missing()
                val file = offlineMermaidAssetFor(request.method, request.url.toString(), request.isForMainFrame)
                    ?: return missing()
                return runCatching {
                    val raw = assets.open("mermaid/${file.packagedName}")
                    val input = if (file.compressed) try {
                        GZIPInputStream(raw)
                    } catch (error: Exception) {
                        raw.close()
                        throw error
                    } else raw
                    WebResourceResponse(file.mime, "UTF-8", 200, "OK", file.offlineResponseHeaders(), input)
                }.getOrElse { missing() }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                disposed || request.isForMainFrame ||
                    offlineMermaidAssetFor(request.method, request.url.toString(), mainFrame = false) != OfflineMermaidAsset.Frame

            override fun onPageFinished(view: WebView, url: String) {
                if (!disposed && url == offlineMermaidHostUrl) documentReady = true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!disposed && request.isForMainFrame) {
                    failed = true
                    onRendererFailure()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failed = true
                release(rendererGone = true)
                onRendererFailure()
                return true
            }
        }
        view.loadUrl(offlineMermaidHostUrl)
    }

    suspend fun render(source: String, width: Int): MermaidImageSize? {
        check(Looper.getMainLooper() == Looper.myLooper())
        if (disposed || failed || started || source.isEmpty() || source.length > 100_000 ||
            !Charsets.UTF_8.newEncoder().canEncode(source)) return null
        started = true
        val request = JSONObject().put("id", 1).put("text", source).put("width", width.coerceIn(160, 4096))
        // Only a Base64 string from native JSON encoding reaches this fixed app-owned script.
        val payload = Base64.encodeToString(request.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return withTimeoutOrNull(30_000) {
            while (!documentReady && !disposed && !failed) delay(40)
            if (disposed || failed || view.url != offlineMermaidHostUrl) return@withTimeoutOrNull null
            val armed = evaluate("window.offlineDiagram.arm(JSON.parse(new TextDecoder().decode(" +
                "Uint8Array.from(atob(${JSONObject.quote(payload)}), c => c.charCodeAt(0)))))")
            if (armed != "true") return@withTimeoutOrNull null
            while (!disposed && !failed) {
                val raw = evaluate("JSON.stringify(window.offlineDiagram.snapshot())")
                val state = runCatching {
                    (JSONTokener(raw.orEmpty()).nextValue() as? String)?.let(::JSONObject)
                }.getOrNull()
                if (state?.optInt("id") == 1) when (state.optString("state")) {
                    "error" -> return@withTimeoutOrNull null
                    "ready" -> {
                        val w = state.optDouble("width")
                        val h = state.optDouble("height")
                        if (!w.isFinite() || !h.isFinite() || w <= 0 || h <= 0 ||
                            w > 4096 || h > 4096 || w * h > 4 * 1024 * 1024) return@withTimeoutOrNull null
                        return@withTimeoutOrNull MermaidImageSize(w, h)
                    }
                }
                delay(100)
            }
            null
        }
    }

    private suspend fun evaluate(script: String): String? = suspendCancellableCoroutine { result ->
        if (disposed || failed) result.resume(null)
        else view.evaluateJavascript(script) { value -> if (result.isActive) result.resume(value) }
    }

    fun dispose() = release(rendererGone = false)

    private fun release(rendererGone: Boolean) {
        check(Looper.getMainLooper() == Looper.myLooper())
        if (disposed) return
        disposed = true
        if (!rendererGone) view.stopLoading()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun missing() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
        mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(byteArrayOf()))
}
