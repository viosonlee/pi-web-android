package org.viosonlee.piweb.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class MermaidPreviewScope(
    val available: suspend () -> Boolean,
    val surface: MermaidSurface,
) {
    var active by mutableStateOf<Any?>(null)
        private set

    fun show(token: Any) { active = token }
    fun close(token: Any) { if (active === token) active = null }
}

internal interface MermaidSurface {
    @Composable fun Content(source: String, onComplete: (Boolean) -> Unit)
}

internal val LocalMermaidPreviewScope = staticCompositionLocalOf<MermaidPreviewScope?> { null }

internal fun canOfferMermaid(source: String, marker: String?, filename: String?, complete: Boolean): Boolean {
    if (!complete || source.isBlank() || source.length > 100_000 || !Charsets.UTF_8.newEncoder().canEncode(source)) return false
    if (marker != null) return marker.equals("mermaid", ignoreCase = true)
    return filename?.substringAfterLast('.', "")?.lowercase(java.util.Locale.ROOT) in setOf("mmd", "mermaid")
}

/** Raw source and copy remain the normal path. An eligible block opens a local host only by tapping Diagram. */
@Composable
internal fun MermaidPreviewPanel(
    source: String,
    marker: String? = null,
    filename: String? = null,
    complete: Boolean,
    raw: @Composable () -> Unit,
) {
    val scope = LocalMermaidPreviewScope.current
    if (scope == null || !canOfferMermaid(source, marker, filename, complete)) {
        raw()
        return
    }
    val token = remember(scope, source, marker, filename, complete) { Any() }
    var eligible by remember(scope, token) { mutableStateOf(false) }
    var highlighted by remember(scope, token) { mutableStateOf(false) }
    var result by remember(scope, token) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(scope, token) {
        eligible = try {
            scope.available()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
    DisposableEffect(scope, token) { onDispose { scope.close(token) } }
    val active = eligible && scope.active === token
    Column {
        Row {
            if (eligible) TextButton(onClick = {
                scope.close(token)
                highlighted = !highlighted
            }) { Text(if (highlighted) "关闭高亮" else "语法高亮") }
            if (eligible) TextButton(onClick = {
                if (active) scope.close(token)
                else { highlighted = false; result = null; scope.show(token) }
            }) { Text(if (active) "查看原文" else "生成图表") }
        }
        if (active && result != false) {
            if (result == null) Text("正在生成图表…", style = MaterialTheme.typography.bodySmall)
            scope.surface.Content(source) { ready ->
                if (scope.active === token) result = ready
            }
        }
        if (!active && highlighted) MermaidHighlightedSource(source)
        else if (!active || result != true) raw()
        if (active && result == false) {
            Text("无法生成图表，原文仍可查看和复制。", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MermaidHighlightedSource(source: String) {
    val colors = MaterialTheme.colorScheme
    var tokens by remember(source) { mutableStateOf(emptyList<MermaidToken>()) }
    LaunchedEffect(source) {
        tokens = withContext(Dispatchers.Default) { scanMermaidSource(source) { ensureActive() } }
    }
    val styled = remember(source, tokens, colors) {
        buildAnnotatedString {
            append(source)
            for (token in tokens) {
                val style = when (token.kind) {
                    MermaidTokenKind.KEYWORD -> SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold)
                    MermaidTokenKind.LITERAL, MermaidTokenKind.NUMBER -> SpanStyle(color = colors.tertiary)
                    MermaidTokenKind.COMMENT -> SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic)
                    MermaidTokenKind.META, MermaidTokenKind.STRING -> SpanStyle(color = colors.secondary)
                    MermaidTokenKind.PUNCTUATION, MermaidTokenKind.OPERATOR -> SpanStyle(color = colors.primary)
                }
                addStyle(style, token.from, token.to)
            }
        }
    }
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
        Text(styled, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}

internal object NativeMermaidSurface : MermaidSurface {
    @Composable
    override fun Content(source: String, onComplete: (Boolean) -> Unit) {
        val finished by rememberUpdatedState(onComplete)
        var host by remember(source) { mutableStateOf<OfflineMermaidWebView?>(null) }
        val ownedViews = remember { java.util.IdentityHashMap<android.view.View, OfflineMermaidWebView>() }
        var failedToCreate by remember(source) { mutableStateOf(false) }
        var size by remember(source) { mutableStateOf<MermaidImageSize?>(null) }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val available = maxWidth.takeIf { it.value.isFinite() && it.value > 0 } ?: 320.dp
            val requested = with(LocalDensity.current) { available.roundToPx() }
            val image = size
            val display = image?.let { minOf(available.value, 900f * (it.width / it.height).toFloat()) }
            val shownWidth = display?.dp ?: available
            val shownHeight = if (display != null && image != null) {
                (display * (image.height / image.width).toFloat()).coerceIn(1f, 900f).dp
            } else 48.dp
            AndroidView(
                factory = { context ->
                    val created = try {
                        OfflineMermaidWebView(context) { finished(false) }
                    } catch (_: RuntimeException) {
                        null
                    } catch (_: LinkageError) {
                        null
                    }
                    if (created == null) {
                        failedToCreate = true
                        android.view.View(context)
                    } else {
                        ownedViews[created.view] = created
                        host = created
                        created.view
                    }
                },
                modifier = Modifier.width(shownWidth).height(shownHeight),
                onReset = null,
                onRelease = { released -> ownedViews.remove(released)?.dispose() },
                update = {},
            )
            val renderer = host
            LaunchedEffect(renderer, source, failedToCreate) {
                if (failedToCreate) finished(false)
                else if (renderer != null) {
                    val rendered = renderMermaidSafely { renderer.render(source, requested) }
                    size = rendered
                    finished(rendered != null)
                }
            }
        }
    }
}
