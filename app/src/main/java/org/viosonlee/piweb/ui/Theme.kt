package org.viosonlee.piweb.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val light = lightColorScheme(
    primary = Color(0xFF006B5C), onPrimary = Color.White,
    primaryContainer = Color(0xFFA2F2DE), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4A635D), secondaryContainer = Color(0xFFCDE8DF),
    onSecondaryContainer = Color(0xFF08201B),
    surface = Color(0xFFF5FBF8), background = Color(0xFFF5FBF8),
    surfaceContainerLow = Color(0xFFEEF5F1), surfaceContainer = Color(0xFFE8EFEC),
    surfaceContainerHigh = Color(0xFFE2EAE6), surfaceContainerHighest = Color(0xFFDDE4E0),
    onSurface = Color(0xFF161D1B), onSurfaceVariant = Color(0xFF3E4945),
    outlineVariant = Color(0xFFBEC9C4),
)
private val dark = darkColorScheme(
    primary = Color(0xFF86D6C3), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005044), onPrimaryContainer = Color(0xFFA2F2DE),
    secondary = Color(0xFFB1CCC4), secondaryContainer = Color(0xFF334B46),
    onSecondaryContainer = Color(0xFFCDE8DF),
    surface = Color(0xFF0F1513), background = Color(0xFF0F1513),
    surfaceContainerLow = Color(0xFF171E1C), surfaceContainer = Color(0xFF1B2220),
    surfaceContainerHigh = Color(0xFF252C2A), surfaceContainerHighest = Color(0xFF303735),
    onSurface = Color(0xFFDDE4E0), onSurfaceVariant = Color(0xFFBEC9C4),
    outlineVariant = Color(0xFF3E4945),
)

private val rounded = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PiWebTheme(content: @Composable () -> Unit) {
    val night = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (night) dynamicDarkColorScheme(LocalContext.current)
            else dynamicLightColorScheme(LocalContext.current)
        night -> dark
        else -> light
    }
    MaterialTheme(colorScheme = colors, shapes = rounded, content = content)
}
