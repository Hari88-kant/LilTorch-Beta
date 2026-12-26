package dev.liltorch.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import dev.liltorch.mobile.domain.model.ThemeMode

data class LilTorchSurfaceExtras(
    val glassBackground: Color,
    val cardGradientTop: Color,
    val cardGradientBottom: Color,
    val hairlineBorder: Color,
    val codeBlockBackground: Color,
    val isDark: Boolean
)

val LocalSurfaceExtras = compositionLocalOf {
    LilTorchSurfaceExtras(
        glassBackground = LilTorchColors.OledSurfaceGlass,
        cardGradientTop = LilTorchColors.OledSurfaceElevated,
        cardGradientBottom = LilTorchColors.OledSurface,
        hairlineBorder = LilTorchColors.OledBorder,
        codeBlockBackground = LilTorchColors.OledCodeBackground,
        isDark = true
    )
}

private val OledDarkColorScheme = darkColorScheme(
    primary = LilTorchColors.Indigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF23254D),
    onPrimaryContainer = LilTorchColors.PeriwinkleGlow,
    secondary = LilTorchColors.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2A1F4A),
    onSecondaryContainer = LilTorchColors.Periwinkle,
    tertiary = LilTorchColors.Periwinkle,
    background = LilTorchColors.OledBackground,
    onBackground = LilTorchColors.DarkTextPrimary,
    surface = LilTorchColors.OledSurface,
    onSurface = LilTorchColors.DarkTextPrimary,
    surfaceVariant = LilTorchColors.OledSurfaceVariant,
    onSurfaceVariant = LilTorchColors.DarkTextSecondary,
    outline = LilTorchColors.OledBorder,
    error = LilTorchColors.Rose
)

private val CharcoalDarkColorScheme = OledDarkColorScheme.copy(
    background = LilTorchColors.CharcoalBackground,
    surface = LilTorchColors.CharcoalSurface,
    surfaceVariant = LilTorchColors.CharcoalSurfaceVariant,
    outline = LilTorchColors.CharcoalBorder
)

private val LightColorScheme = lightColorScheme(
    primary = LilTorchColors.Indigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF),
    onPrimaryContainer = Color(0xFF262A7A),
    secondary = LilTorchColors.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF3E227D),
    tertiary = Color(0xFF4F46E5),
    background = LilTorchColors.LightBackground,
    onBackground = LilTorchColors.LightTextPrimary,
    surface = LilTorchColors.LightSurface,
    onSurface = LilTorchColors.LightTextPrimary,
    surfaceVariant = LilTorchColors.LightSurfaceVariant,
    onSurfaceVariant = LilTorchColors.LightTextSecondary,
    outline = LilTorchColors.LightBorder,
    error = Color(0xFFDC2626)
)

@Composable
fun LilTorchTheme(
    themeMode: ThemeMode = ThemeMode.OLED_DARK,
    reducedMotionOverride: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.OLED_DARK, ThemeMode.CHARCOAL_DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }
    val scheme = when {
        !useDark -> LightColorScheme
        themeMode == ThemeMode.CHARCOAL_DARK -> CharcoalDarkColorScheme
        else -> OledDarkColorScheme
    }
    val extras = when {
        !useDark -> LilTorchSurfaceExtras(
            glassBackground = Color(0xECFFFFFF),
            cardGradientTop = LilTorchColors.LightSurface,
            cardGradientBottom = LilTorchColors.LightSurfaceElevated,
            hairlineBorder = LilTorchColors.LightBorder,
            codeBlockBackground = LilTorchColors.LightCodeBackground,
            isDark = false
        )
        themeMode == ThemeMode.CHARCOAL_DARK -> LilTorchSurfaceExtras(
            glassBackground = Color(0xD9171A24),
            cardGradientTop = LilTorchColors.CharcoalSurfaceElevated,
            cardGradientBottom = LilTorchColors.CharcoalSurface,
            hairlineBorder = LilTorchColors.CharcoalBorder,
            codeBlockBackground = LilTorchColors.CharcoalCodeBackground,
            isDark = true
        )
        else -> LilTorchSurfaceExtras(
            glassBackground = LilTorchColors.OledSurfaceGlass,
            cardGradientTop = LilTorchColors.OledSurfaceElevated,
            cardGradientBottom = LilTorchColors.OledSurface,
            hairlineBorder = LilTorchColors.OledBorder,
            codeBlockBackground = LilTorchColors.OledCodeBackground,
            isDark = true
        )
    }

    CompositionLocalProvider(LocalSurfaceExtras provides extras) {
        ProvideMotionSettings(userReducedMotionOverride = reducedMotionOverride) {
            MaterialTheme(
                colorScheme = scheme,
                typography = LilTorchTypography,
                content = content
            )
        }
    }
}
