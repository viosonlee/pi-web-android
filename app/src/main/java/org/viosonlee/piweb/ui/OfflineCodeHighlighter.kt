package org.viosonlee.piweb.ui

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Executor
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface CodeHighlighter {
    suspend fun highlight(source: String, language: String?, basename: String?): List<SyntaxStyleSpan>?
}

private const val HIGHLIGHT_ASSET = "highlight/pi-web-highlight-common-11.12.0.js.gz"
private const val MAX_ASSET_BYTES = 768 * 1024
private const val EVALUATION_BUDGET_MS = 4_000L
private val sandboxSlot = Mutex()
private val assetReadLane = Dispatchers.IO
private val futureCallbacks = Executor { task -> assetReadLane.dispatch(kotlin.coroutines.EmptyCoroutineContext, task) }

/** An APK-owned tokenizer, never browser plugins, network origins or executed user source. */
internal class OfflineCodeHighlighter(context: Context) : CodeHighlighter {
    private val appContext = context.applicationContext

    override suspend fun highlight(source: String, language: String?, basename: String?): List<SyntaxStyleSpan>? {
        val call = makeHighlightCall(source, language, basename) ?: return null
        return try {
            withContext(assetReadLane) {
                // Budget includes waiting for another source block. No unbounded isolate fan-out.
                withTimeoutOrNull(EVALUATION_BUDGET_MS) {
                    sandboxSlot.withLock {
                        if (!JavaScriptSandbox.isSupported()) return@withLock null
                        val bundle = appContext.assets.open(HIGHLIGHT_ASSET).use { stream ->
                            val bytes = GZIPInputStream(stream).use { it.readCodeAsset() } ?: return@withLock null
                            bytes.decodeToString(throwOnInvalidSequence = true)
                        }
                        // Do not cancel the connection future: close a late abandoned sandbox instead.
                        val sandbox = JavaScriptSandbox.createConnectedInstanceAsync(appContext)
                            .awaitOwned { orphan -> orphan.close() }
                        sandbox.use {
                            val params = IsolateStartupParameters()
                            if (it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                                params.setMaxHeapSizeBytes(32L * 1024 * 1024)
                            }
                            if (it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                                params.setMaxEvaluationReturnSizeBytes(MAX_HIGHLIGHT_PAYLOAD_UNITS)
                            }
                            it.createIsolate(params).use { isolate ->
                                isolate.evaluateJavaScriptAsync(bundle).awaitOwned()
                                val payload = isolate.evaluateJavaScriptAsync(call).awaitOwned()
                                decodeSyntaxStyles(source, payload)
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Do not log remote source or interpreter diagnostics. Raw is always usable.
            null
        }
    }
}

private fun InputStream.readCodeAsset(): ByteArray? {
    val data = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return data.toByteArray()
        if (count == 0 || data.size() + count > MAX_ASSET_BYTES) return null
        data.write(buffer, 0, count)
    }
}

private suspend fun <T> ListenableFuture<T>.awaitOwned(onAbandoned: (T) -> Unit = {}): T =
    suspendCancellableCoroutine { continuation ->
        addListener({
            try {
                val value = get() // Listener runs only after completion.
                continuation.resume(value) { _, lost, _ -> futureCallbacks.execute { onAbandoned(lost) } }
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }, futureCallbacks)
    }

private const val HEX = "0123456789abcdef"

/** Write every UTF-16 code unit as a JS string escape, so no input enters code syntax. */
private fun StringBuilder.stringLiteral(value: String?) {
    if (value == null) {
        append("null")
        return
    }
    append('"')
    for (char in value) {
        val unit = char.code
        append("\\u")
        append(HEX[unit ushr 12]).append(HEX[(unit ushr 8) and 15])
        append(HEX[(unit ushr 4) and 15]).append(HEX[unit and 15])
    }
    append('"')
}

internal fun makeHighlightCall(source: String, language: String?, basename: String?): String? {
    if (source.isEmpty() || source.length > MAX_HIGHLIGHT_SOURCE_UNITS) return null
    val languageHint = language?.trim()?.takeWhile { !it.isWhitespace() }?.takeIf { it.length in 1..64 }
    val filename = basename?.substringAfterLast('/')?.substringAfterLast('\\')
        ?.takeIf { it.length in 1..255 && '.' in it }
    if (languageHint == null && filename == null) return null
    return buildString {
        append("piWebHighlightSpans(")
        stringLiteral(source)
        append(',')
        stringLiteral(languageHint)
        append(',')
        stringLiteral(filename)
        append(')')
    }
}
