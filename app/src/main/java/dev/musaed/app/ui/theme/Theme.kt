package dev.musaed.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FC7A6),
    onPrimary = Color(0xFF0B2A1F),
    primaryContainer = Color(0xFF1E3A2E),
    onPrimaryContainer = Color(0xFFCFE9DC),
    secondary = Color(0xFFB9C7BF),
    onSecondary = Color(0xFF22302A),
    background = Color(0xFF121513),
    onBackground = Color(0xFFECEDE9),
    surface = Color(0xFF1A1E1B),
    onSurface = Color(0xFFECEDE9),
    surfaceVariant = Color(0xFF252A26),
    surfaceContainerLowest = Color(0xFF0D100E),
    surfaceContainerLow = Color(0xFF171B18),
    surfaceContainer = Color(0xFF1C211D),
    surfaceContainerHigh = Color(0xFF262B27),
    surfaceContainerHighest = Color(0xFF30352F),
    onSurfaceVariant = Color(0xFFB7BCB6),
    outline = Color(0xFF3B423C),
    outlineVariant = Color(0xFF2C322D),
    error = Color(0xFFFFB4A8),
    onError = Color(0xFF5F140B)
)

/**
 * Musaed's own palette: a warm paper background and a deep green ink, from the app's own
 * design. No borrowed brand colours anywhere.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF1C4F3D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE2EDE7),
    onPrimaryContainer = Color(0xFF11322A),
    secondary = Color(0xFF4A6B5C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDEFE9),
    onSecondaryContainer = Color(0xFF25332C),
    background = Color(0xFFFAF8F3),
    onBackground = Color(0xFF1C1C19),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1C1C19),
    surfaceVariant = Color(0xFFF1EFE7),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F5EE),
    surfaceContainer = Color(0xFFF2EFE6),
    surfaceContainerHigh = Color(0xFFECE9DF),
    surfaceContainerHighest = Color(0xFFE6E2D6),
    onSurfaceVariant = Color(0xFF5C5C55),
    outline = Color(0xFFD8D4C7),
    outlineVariant = Color(0xFFE7E3D7),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val AppTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun MusaedTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // The app is Arabic-first: the whole tree is laid out right-to-left so rows, icons and
    // back gestures mirror the way an Arabic reader expects.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography,
            content = content
        )
    }
}
