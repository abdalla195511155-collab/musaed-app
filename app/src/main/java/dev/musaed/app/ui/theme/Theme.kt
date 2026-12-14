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

/**
 * The design's palette, sampled from the map rather than guessed: ground #12110F, cards and
 * sheets #21201C, the tinted selected row #34211A, the terracotta accent #C8613E, the inset
 * field #2B2A25, the warm off-white text #EFECE5 and the muted text #A29E93.
 *
 * Four values the map never shows, chosen here: the error red #E5484D (far enough from the
 * accent that a failure is not read as an accent), the muted gold tertiary #B8A06A, the
 * disabled ratios, which are Material's own, and the 1 dp hairline, which is #2B2A25.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFFC8613E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF34211A),
    onPrimaryContainer = Color(0xFFF3DDD2),
    secondary = Color(0xFFA29E93),
    onSecondary = Color(0xFF1A1917),
    tertiary = Color(0xFFB8A06A),
    onTertiary = Color(0xFF201A0C),
    background = Color(0xFF12110F),
    onBackground = Color(0xFFEFECE5),
    surface = Color(0xFF21201C),
    onSurface = Color(0xFFEFECE5),
    surfaceVariant = Color(0xFF2B2A25),
    surfaceContainerLowest = Color(0xFF0A0907),
    surfaceContainerLow = Color(0xFF1B1A17),
    surfaceContainer = Color(0xFF21201C),
    surfaceContainerHigh = Color(0xFF2B2A25),
    surfaceContainerHighest = Color(0xFF34322C),
    onSurfaceVariant = Color(0xFFA29E93),
    outline = Color(0xFF3A3831),
    outlineVariant = Color(0xFF2B2A25),
    error = Color(0xFFE5484D),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF4A1D1C),
    onErrorContainer = Color(0xFFFFD9D6)
)

/**
 * The light palette, kept whole and unchanged so a reader who picks light still gets the app's
 * original warm paper and deep green ink. Dark is the default and the one that matches the map.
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
