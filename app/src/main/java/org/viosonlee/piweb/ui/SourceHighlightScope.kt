package org.viosonlee.piweb.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.SourceRenderer
import org.viosonlee.piweb.api.SourceRendererEligibility
import org.viosonlee.piweb.api.sourceRendererAvailability

internal val LocalCodeHighlighter = staticCompositionLocalOf<CodeHighlighter?> { null }

/** Network metadata is looked up only when a potential source block actually needs it. */
@Composable
internal fun SourceHighlightScope(client: PiWebClient, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val highlighter = remember(client, context) {
        val engine = OfflineCodeHighlighter(context)
        val availabilityLock = Mutex()
        var eligible: Boolean? = null
        CodeHighlighter { source, language, basename ->
            val supported = availabilityLock.withLock {
                eligible ?: try {
                    (client.sourceRendererAvailability()[SourceRenderer.HIGHLIGHT] is SourceRendererEligibility.Eligible)
                        .also { eligible = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false.also { eligible = it }
                }
            }
            if (supported) engine.highlight(source, language, basename) else null
        }
    }
    CompositionLocalProvider(LocalCodeHighlighter provides highlighter, content = content)
}

@Composable
internal fun highlightedSource(
    source: String,
    language: String? = null,
    basename: String? = null,
    enabled: Boolean = true,
): AnnotatedString {
    val highlighter = LocalCodeHighlighter.current
    var spans by remember(highlighter, source, language, basename, enabled) {
        mutableStateOf<List<SyntaxStyleSpan>?>(null)
    }
    LaunchedEffect(highlighter, source, language, basename, enabled) {
        if (enabled && highlighter != null && source.isNotEmpty() && source.length <= MAX_HIGHLIGHT_SOURCE_UNITS &&
            (!language.isNullOrBlank() || basename?.contains('.') == true)) {
            spans = highlighter.highlight(source, language, basename)
        }
    }
    val colors = MaterialTheme.colorScheme
    return remember(source, spans, colors) {
        val active = spans
        if (active.isNullOrEmpty()) AnnotatedString(source) else buildAnnotatedString {
            append(source)
            for (span in active) {
                val color = when (span.kind) {
                    SyntaxStyleKind.COMMENT -> colors.onSurfaceVariant
                    SyntaxStyleKind.STRING, SyntaxStyleKind.REGEXP, SyntaxStyleKind.ADDITION,
                    SyntaxStyleKind.ATTRIBUTE -> colors.tertiary
                    SyntaxStyleKind.LITERAL, SyntaxStyleKind.NUMBER, SyntaxStyleKind.VARIABLE,
                    SyntaxStyleKind.PROPERTY, SyntaxStyleKind.SYMBOL -> colors.secondary
                    SyntaxStyleKind.DELETION -> colors.error
                    else -> colors.primary
                }
                if (span.start in 0 until span.end && span.end <= source.length) {
                    addStyle(SpanStyle(color = color), span.start, span.end)
                }
            }
        }
    }
}
