package com.melonhu.echovault.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
internal data class VaultSemanticColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val highlight: Color,
    val onHighlight: Color,
    val highlightContainer: Color,
    val onHighlightContainer: Color
)

private val LightVaultSemanticColors = VaultSemanticColors(
    success = Color(0xFF146C43),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD1F2DF),
    onSuccessContainer = Color(0xFF072114),
    warning = Color(0xFF945700),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE5BF),
    onWarningContainer = Color(0xFF301900),
    highlight = Color(0xFF6A5100),
    onHighlight = Color(0xFFFFFFFF),
    highlightContainer = Color(0xFFFFE7A3),
    onHighlightContainer = Color(0xFF211800)
)

private val DarkVaultSemanticColors = VaultSemanticColors(
    success = Color(0xFF7ADBA2),
    onSuccess = Color(0xFF00391D),
    successContainer = Color(0xFF00522C),
    onSuccessContainer = Color(0xFFD1F2DF),
    warning = Color(0xFFFFB961),
    onWarning = Color(0xFF4F2B00),
    warningContainer = Color(0xFF704000),
    onWarningContainer = Color(0xFFFFE5BF),
    highlight = Color(0xFFF3C853),
    onHighlight = Color(0xFF3A2B00),
    highlightContainer = Color(0xFF543F00),
    onHighlightContainer = Color(0xFFFFE7A3)
)

internal val LocalVaultSemanticColors = staticCompositionLocalOf { LightVaultSemanticColors }

internal object VaultTheme {
    val semanticColors: VaultSemanticColors
        @Composable get() = LocalVaultSemanticColors.current
}

internal object VaultDimens {
    val ScreenHorizontal = 16.dp
    val SectionGap = 12.dp
    val CardPadding = 16.dp
    val HeroPadding = 20.dp
    val ItemGap = 10.dp
    val BottomNavClearance = 24.dp
}

/**
 * Applies tabular numerals ("tnum") so timestamps, audio durations, counters,
 * and download progress stay horizontally aligned without jitter.
 */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val VaultLightColors = lightColorScheme(
    primary = Color(0xFF00647B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC2ECFC),
    onPrimaryContainer = Color(0xFF001F28),
    secondary = Color(0xFF4A626B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE7F1),
    onSecondaryContainer = Color(0xFF061E26),
    tertiary = Color(0xFF595D7E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE0E0FF),
    onTertiaryContainer = Color(0xFF161A37),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5F9FB),
    onBackground = Color(0xFF171C1F),
    surface = Color(0xFFF5F9FB),
    onSurface = Color(0xFF171C1F),
    surfaceVariant = Color(0xFFDCE4E8),
    onSurfaceVariant = Color(0xFF3F484C),
    surfaceDim = Color(0xFFD6DCDF),
    surfaceBright = Color(0xFFF8FCFE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF4F7),
    surfaceContainer = Color(0xFFE9EEF1),
    surfaceContainerHigh = Color(0xFFE3E8EC),
    surfaceContainerHighest = Color(0xFFDDE3E7),
    outline = Color(0xFF6F787D),
    outlineVariant = Color(0xFFBEC8CD),
    inverseSurface = Color(0xFF2B3134),
    inverseOnSurface = Color(0xFFECF1F4),
    inversePrimary = Color(0xFF72D2EE),
    scrim = Color(0xFF000000)
)

private val VaultDarkColors = darkColorScheme(
    primary = Color(0xFF72D2EE),
    onPrimary = Color(0xFF003543),
    primaryContainer = Color(0xFF004D60),
    onPrimaryContainer = Color(0xFFC2ECFC),
    secondary = Color(0xFFB1CBD5),
    onSecondary = Color(0xFF1C343C),
    secondaryContainer = Color(0xFF334A53),
    onSecondaryContainer = Color(0xFFCDE7F1),
    tertiary = Color(0xFFC2C4EB),
    onTertiary = Color(0xFF2B2F4D),
    tertiaryContainer = Color(0xFF414565),
    onTertiaryContainer = Color(0xFFE0E0FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0D1316),
    onBackground = Color(0xFFDEE3E6),
    surface = Color(0xFF0D1316),
    onSurface = Color(0xFFDEE3E6),
    surfaceVariant = Color(0xFF3F484C),
    onSurfaceVariant = Color(0xFFBEC8CD),
    surfaceDim = Color(0xFF0D1316),
    surfaceBright = Color(0xFF33393C),
    surfaceContainerLowest = Color(0xFF080E10),
    surfaceContainerLow = Color(0xFF151B1E),
    surfaceContainer = Color(0xFF1A2023),
    surfaceContainerHigh = Color(0xFF242A2E),
    surfaceContainerHighest = Color(0xFF2F3539),
    outline = Color(0xFF899297),
    outlineVariant = Color(0xFF3F484C),
    inverseSurface = Color(0xFFDEE3E6),
    inverseOnSurface = Color(0xFF2B3134),
    inversePrimary = Color(0xFF00647B),
    scrim = Color(0xFF000000)
)

private val VaultTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.15).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.1.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.2.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.25.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.25.sp
    )
)

private val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun EchoVaultTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> VaultDarkColors
        else -> VaultLightColors
    }
    val semanticColors = if (darkTheme) DarkVaultSemanticColors else LightVaultSemanticColors

    CompositionLocalProvider(LocalVaultSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VaultTypography,
            shapes = VaultShapes,
            content = content
        )
    }
}
