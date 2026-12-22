package org.viosonlee.piweb.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Restrained blue/teal with a quiet violet accent for a focused, technical workspace. */
private val light = lightColorScheme(
    primary = Color(0xFF365C8D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E5FF),
    onPrimaryContainer = Color(0xFF102F58),
    secondary = Color(0xFF49616F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0E7F4),
    onSecondaryContainer = Color(0xFF102D3A),
    tertiary = Color(0xFF665A86),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE9DDFF),
    onTertiaryContainer = Color(0xFF251A43),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF191C22),
    surface = Color(0xFFF6F8FC),
    onSurface = Color(0xFF191C22),
    surfaceVariant = Color(0xFFE1E6EF),
    onSurfaceVariant = Color(0xFF414957),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F3F8),
    surfaceContainer = Color(0xFFEAEFF5),
    surfaceContainerHigh = Color(0xFFE4E9F1),
    surfaceContainerHighest = Color(0xFFDDE4ED),
    outline = Color(0xFF727B89),
    outlineVariant = Color(0xFFC2C9D4),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2E3138),
    inverseOnSurface = Color(0xFFF0F0F7),
    inversePrimary = Color(0xFFA9C8FF),
)

private val dark = darkColorScheme(
    primary = Color(0xFFA9C8FF),
    onPrimary = Color(0xFF17365F),
    primaryContainer = Color(0xFF294872),
    onPrimaryContainer = Color(0xFFD8E5FF),
    secondary = Color(0xFFB4CAD8),
    onSecondary = Color(0xFF1E333F),
    secondaryContainer = Color(0xFF344A57),
    onSecondaryContainer = Color(0xFFD0E7F4),
    tertiary = Color(0xFFD0BDF4),
    onTertiary = Color(0xFF382B55),
    tertiaryContainer = Color(0xFF4E416B),
    onTertiaryContainer = Color(0xFFE9DDFF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF10141B),
    onBackground = Color(0xFFE1E5EE),
    surface = Color(0xFF10141B),
    onSurface = Color(0xFFE1E5EE),
    surfaceVariant = Color(0xFF3D4653),
    onSurfaceVariant = Color(0xFFC0C8D4),
    surfaceContainerLowest = Color(0xFF0B0F15),
    surfaceContainerLow = Color(0xFF171C24),
    surfaceContainer = Color(0xFF1B212B),
    surfaceContainerHigh = Color(0xFF252C37),
    surfaceContainerHighest = Color(0xFF303845),
    outline = Color(0xFF8B95A3),
    outlineVariant = Color(0xFF414A57),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE1E5EE),
    inverseOnSurface = Color(0xFF2D3139),
    inversePrimary = Color(0xFF42618F),
)

private val piWebShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

// A compact, legible hierarchy: titles carry more weight while dense operational
// information remains comfortably readable without competing with the content.
private val piWebTypography = Typography(
    displayLarge = TextStyle(fontSize = 57.sp, lineHeight = 64.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.25).sp),
    displayMedium = TextStyle(fontSize = 45.sp, lineHeight = 52.sp, fontWeight = FontWeight.Normal),
    displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Normal),
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.15.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.35.sp),
)

@Composable
fun PiWebTheme(content: @Composable () -> Unit) {
    val night = isSystemInDarkTheme()
    val context = LocalContext.current
    // Preserve Android 12+ wallpaper-derived color while retaining a deliberate,
    // accessible blue/teal palette on older devices.
    val colors = when {
        Build.VERSION.SDK_INT >= 31 && night -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        night -> dark
        else -> light
    }

    MaterialTheme(
        colorScheme = colors,
        typography = piWebTypography,
        shapes = piWebShapes,
        content = content,
    )
}
