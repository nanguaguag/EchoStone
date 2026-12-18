package com.melonhu.echovault.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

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

private val ForestTealLightColors = lightColorScheme(
    primary = Color(0xFF146C53),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA7F2D4),
    onPrimaryContainer = Color(0xFF002116),
    secondary = Color(0xFF4B6359),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCEE9DB),
    onSecondaryContainer = Color(0xFF082017),
    tertiary = Color(0xFF406375),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC3E8FD),
    onTertiaryContainer = Color(0xFF001E2B),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5FBF7),
    onBackground = Color(0xFF171D1A),
    surface = Color(0xFFF5FBF7),
    onSurface = Color(0xFF171D1A),
    surfaceVariant = Color(0xFFDBE5DE),
    onSurfaceVariant = Color(0xFF404944),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5F0),
    surfaceContainer = Color(0xFFE9EFEB),
    surfaceContainerHigh = Color(0xFFE3EAE5),
    surfaceContainerHighest = Color(0xFFDDE4E0),
    outline = Color(0xFF707973),
    outlineVariant = Color(0xFFBFC9C2)
)

private val ForestTealDarkColors = darkColorScheme(
    primary = Color(0xFF8CD5B9),
    onPrimary = Color(0xFF003829),
    primaryContainer = Color(0xFF00513C),
    onPrimaryContainer = Color(0xFFA7F2D4),
    secondary = Color(0xFFB2CCC0),
    onSecondary = Color(0xFF1E352C),
    secondaryContainer = Color(0xFF344C42),
    onSecondaryContainer = Color(0xFFCEE9DB),
    tertiary = Color(0xFFA8CCE0),
    onTertiary = Color(0xFF0C3445),
    tertiaryContainer = Color(0xFF284B5C),
    onTertiaryContainer = Color(0xFFC3E8FD),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1512),
    onBackground = Color(0xFFDFE4E0),
    surface = Color(0xFF0F1512),
    onSurface = Color(0xFFDFE4E0),
    surfaceVariant = Color(0xFF404944),
    onSurfaceVariant = Color(0xFFBFC9C2),
    surfaceContainerLowest = Color(0xFF0A0F0D),
    surfaceContainerLow = Color(0xFF171D1A),
    surfaceContainer = Color(0xFF1B211E),
    surfaceContainerHigh = Color(0xFF252B28),
    surfaceContainerHighest = Color(0xFF303633),
    outline = Color(0xFF89938D),
    outlineVariant = Color(0xFF404944)
)

private val IndigoInkLightColors = lightColorScheme(
    primary = Color(0xFF395BA9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF575E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBE2F9),
    onSecondaryContainer = Color(0xFF141B2C),
    tertiary = Color(0xFF725573),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCD7FA),
    onTertiaryContainer = Color(0xFF2A132C),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF8F9FF),
    onBackground = Color(0xFF191B23),
    surface = Color(0xFFF8F9FF),
    onSurface = Color(0xFF191B23),
    surfaceVariant = Color(0xFFE1E2EC),
    onSurfaceVariant = Color(0xFF44464F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3FA),
    surfaceContainer = Color(0xFFECEDF4),
    surfaceContainerHigh = Color(0xFFE6E8EF),
    surfaceContainerHighest = Color(0xFFE0E2E9),
    outline = Color(0xFF757780),
    outlineVariant = Color(0xFFC5C6D0)
)

private val IndigoInkDarkColors = darkColorScheme(
    primary = Color(0xFFB1C5FF),
    onPrimary = Color(0xFF002C70),
    primaryContainer = Color(0xFF1D438F),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293042),
    secondaryContainer = Color(0xFF3F4759),
    onSecondaryContainer = Color(0xFFDBE2F9),
    tertiary = Color(0xFFDFBBDF),
    onTertiary = Color(0xFF412743),
    tertiaryContainer = Color(0xFF593D5A),
    onTertiaryContainer = Color(0xFFFCD7FA),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF11131A),
    onBackground = Color(0xFFE2E2EA),
    surface = Color(0xFF11131A),
    onSurface = Color(0xFFE2E2EA),
    surfaceVariant = Color(0xFF44464F),
    onSurfaceVariant = Color(0xFFC5C6D0),
    surfaceContainerLowest = Color(0xFF0C0E14),
    surfaceContainerLow = Color(0xFF191B23),
    surfaceContainer = Color(0xFF1D2027),
    surfaceContainerHigh = Color(0xFF272A31),
    surfaceContainerHighest = Color(0xFF32353C),
    outline = Color(0xFF8F9099),
    outlineVariant = Color(0xFF44464F)
)

private val AmberOchreLightColors = lightColorScheme(
    primary = Color(0xFF8C5000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDCBE),
    onPrimaryContainer = Color(0xFF2D1600),
    secondary = Color(0xFF735943),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDCBE),
    onSecondaryContainer = Color(0xFF291807),
    tertiary = Color(0xFF5A6238),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDEE7B2),
    onTertiaryContainer = Color(0xFF181E00),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F5),
    onBackground = Color(0xFF221A13),
    surface = Color(0xFFFFF8F5),
    onSurface = Color(0xFF221A13),
    surfaceVariant = Color(0xFFF3DFD1),
    onSurfaceVariant = Color(0xFF51443A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF2EB),
    surfaceContainer = Color(0xFFF6ECE5),
    surfaceContainerHigh = Color(0xFFF0E6DF),
    surfaceContainerHighest = Color(0xFFEBE1D9),
    outline = Color(0xFF837469),
    outlineVariant = Color(0xFFD6C3B6)
)

private val AmberOchreDarkColors = darkColorScheme(
    primary = Color(0xFFFFB870),
    onPrimary = Color(0xFF4A2800),
    primaryContainer = Color(0xFF6B3B00),
    onPrimaryContainer = Color(0xFFFFDCBE),
    secondary = Color(0xFFE2C0A4),
    onSecondary = Color(0xFF412C19),
    secondaryContainer = Color(0xFF59422D),
    onSecondaryContainer = Color(0xFFFFDCBE),
    tertiary = Color(0xFFC2CB98),
    onTertiary = Color(0xFF2C330E),
    tertiaryContainer = Color(0xFF424A23),
    onTertiaryContainer = Color(0xFFDEE7B2),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF19120C),
    onBackground = Color(0xFFEFE0D6),
    surface = Color(0xFF19120C),
    onSurface = Color(0xFFEFE0D6),
    surfaceVariant = Color(0xFF51443A),
    onSurfaceVariant = Color(0xFFD6C3B6),
    surfaceContainerLowest = Color(0xFF140D07),
    surfaceContainerLow = Color(0xFF221A13),
    surfaceContainer = Color(0xFF261E17),
    surfaceContainerHigh = Color(0xFF312821),
    surfaceContainerHighest = Color(0xFF3C332B),
    outline = Color(0xFF9E8E81),
    outlineVariant = Color(0xFF51443A)
)

private val RoseQuartzLightColors = lightColorScheme(
    primary = Color(0xFF984061),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFD9E2),
    onPrimaryContainer = Color(0xFF3E001D),
    secondary = Color(0xFF74565F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFD9E2),
    onSecondaryContainer = Color(0xFF2B151C),
    tertiary = Color(0xFF7C5635),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDCC1),
    onTertiaryContainer = Color(0xFF2E1500),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F8),
    onBackground = Color(0xFF22191C),
    surface = Color(0xFFFFF8F8),
    onSurface = Color(0xFF22191C),
    surfaceVariant = Color(0xFFF2DDE1),
    onSurfaceVariant = Color(0xFF514346),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFDF1F3),
    surfaceContainer = Color(0xFFF7EBED),
    surfaceContainerHigh = Color(0xFFF1E5E7),
    surfaceContainerHighest = Color(0xFFEBE0E2),
    outline = Color(0xFF837377),
    outlineVariant = Color(0xFFD5C2C6)
)

private val RoseQuartzDarkColors = darkColorScheme(
    primary = Color(0xFFFFB0C8),
    onPrimary = Color(0xFF5E1133),
    primaryContainer = Color(0xFF7B2949),
    onPrimaryContainer = Color(0xFFFFD9E2),
    secondary = Color(0xFFE3BDC6),
    onSecondary = Color(0xFF422931),
    secondaryContainer = Color(0xFF5A3F47),
    onSecondaryContainer = Color(0xFFFFD9E2),
    tertiary = Color(0xFFEFBD94),
    onTertiary = Color(0xFF48290C),
    tertiaryContainer = Color(0xFF623F20),
    onTertiaryContainer = Color(0xFFFFDCC1),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF191114),
    onBackground = Color(0xFFEFDFE2),
    surface = Color(0xFF191114),
    onSurface = Color(0xFFEFDFE2),
    surfaceVariant = Color(0xFF514346),
    onSurfaceVariant = Color(0xFFD5C2C6),
    surfaceContainerLowest = Color(0xFF140C0E),
    surfaceContainerLow = Color(0xFF22191C),
    surfaceContainer = Color(0xFF261D20),
    surfaceContainerHigh = Color(0xFF31272A),
    surfaceContainerHighest = Color(0xFF3C3235),
    outline = Color(0xFF9E8C90),
    outlineVariant = Color(0xFF514346)
)

private val VioletMistLightColors = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFEF7FF),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FA),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0)
)

private val VioletMistDarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF141218),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F)
)

private fun accentColorScheme(accentColor: VaultAccentColor, darkTheme: Boolean): ColorScheme =
    when (accentColor) {
        VaultAccentColor.SLATE_CYAN -> if (darkTheme) VaultDarkColors else VaultLightColors
        VaultAccentColor.FOREST_TEAL -> if (darkTheme) ForestTealDarkColors else ForestTealLightColors
        VaultAccentColor.INDIGO_INK -> if (darkTheme) IndigoInkDarkColors else IndigoInkLightColors
        VaultAccentColor.AMBER_OCHRE -> if (darkTheme) AmberOchreDarkColors else AmberOchreLightColors
        VaultAccentColor.ROSE_QUARTZ -> if (darkTheme) RoseQuartzDarkColors else RoseQuartzLightColors
        VaultAccentColor.VIOLET_MIST -> if (darkTheme) VioletMistDarkColors else VioletMistLightColors
    }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun EchoVaultTheme(
    appearance: AppearanceSettings,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (appearance.themeMode) {
        VaultThemeMode.SYSTEM -> systemDark
        VaultThemeMode.LIGHT -> false
        VaultThemeMode.DARK -> true
    }
    EchoVaultTheme(
        darkTheme = darkTheme,
        dynamicColor = appearance.effectiveDynamicColor(),
        accentColor = appearance.accentColor,
        content = content
    )
}

@Composable
internal fun EchoVaultTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    accentColor: VaultAccentColor = VaultAccentColor.SLATE_CYAN,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> accentColorScheme(accentColor, darkTheme)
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
