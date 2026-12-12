package app.skufinder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.skufinder.ThemeMode

/** "Field Tool" style: high contrast, one safety-yellow accent for actions. */
@Immutable
data class FieldColors(
    val dark: Boolean,
    val accent: Color = Color(0xFFFFD400),
    val onAccent: Color = Color(0xFF111111),
    val exact: Color = Color(0xFF2BD576),
    val partial: Color = Color(0xFF4FA8FF),
    /** Partial-match text on the app background (needs more contrast than the badge fill). */
    val partialText: Color,
    val banner: Color,
    val bannerBorder: Color,
    /** Scanner controls drawn over the camera picture. */
    val overlay: Color,
    val onOverlay: Color,
)

val DarkField = FieldColors(
    dark = true, partialText = Color(0xFF9CCBFF), banner = Color(0xFF2B2610), bannerBorder = Color(0xFF5C4F0A),
    overlay = Color(0xE60E1116), onOverlay = Color(0xFFE8EAED),
)
val LightField = FieldColors(
    dark = false, partialText = Color(0xFF1D5FB8), banner = Color(0xFFFFF6CC), bannerBorder = Color(0xFFE6C200),
    overlay = Color(0xEBFFFFFF), onOverlay = Color(0xFF111418),
)

val LocalField = staticCompositionLocalOf { DarkField }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFFFD400), onPrimary = Color(0xFF111111),
    background = Color(0xFF0E1116), onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF0E1116), onSurface = Color(0xFFE8EAED),
    surfaceContainer = Color(0xFF171B22), surfaceContainerHigh = Color(0xFF171B22), surfaceContainerHighest = Color(0xFF20252D),
    surfaceVariant = Color(0xFF2A2E36), onSurfaceVariant = Color(0xFFA9AFB8),
    outline = Color(0xFF2A2E36), outlineVariant = Color(0xFF2A2E36),
    inverseSurface = Color(0xFFE8EAED), inverseOnSurface = Color(0xFF111418),
    error = Color(0xFFFF8A80),
)
private val LightScheme = lightColorScheme(
    // Yellow text on white is unreadable, so "primary" (used for text buttons, focus) is near-black in light mode;
    // the big yellow buttons use LocalField.accent directly.
    primary = Color(0xFF111418), onPrimary = Color.White,
    background = Color(0xFFF5F6F8), onBackground = Color(0xFF111418),
    surface = Color(0xFFF5F6F8), onSurface = Color(0xFF111418),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFEEF0F3),
    surfaceVariant = Color(0xFFD9DCE1), onSurfaceVariant = Color(0xFF5A6270),
    outline = Color(0xFFD9DCE1), outlineVariant = Color(0xFFD9DCE1),
    inverseSurface = Color(0xFF111418), inverseOnSurface = Color.White,
    error = Color(0xFFB3261E),
)

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    CompositionLocalProvider(LocalField provides if (dark) DarkField else LightField) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
    }
}

/** Fixed colours used on top of the live camera picture in both themes. */
object ScanColors {
    val Near = Color(0xFFFFB300)
    val Debug = Color(0xB3FFFFFF)
}
