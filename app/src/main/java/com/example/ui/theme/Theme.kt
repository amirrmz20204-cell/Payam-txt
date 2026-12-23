package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val GerehDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = OnSignalEmerald,
    primaryContainer = SignalTealContainer,
    onPrimaryContainer = SignalEmerald,
    secondary = CipherBlue,
    onSecondary = ObsidianBg,
    secondaryContainer = ObsidianSurfaceHighest,
    onSecondaryContainer = FrostText,
    tertiary = CautionAmber,
    onTertiary = ObsidianBg,
    tertiaryContainer = CautionAmberContainer,
    onTertiaryContainer = CautionAmber,
    error = PanicCrimson,
    onError = FrostText,
    errorContainer = PanicCrimsonContainer,
    onErrorContainer = PanicCrimson,
    background = ObsidianBg,
    onBackground = FrostText,
    surface = ObsidianSurface,
    onSurface = FrostText,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = MistText,
    outline = SlateBorder
)

private val GerehLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightSurface,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightPrimary,
    secondary = CipherBlue,
    onSecondary = LightOnBg,
    secondaryContainer = LightSurfaceHigh,
    onSecondaryContainer = LightOnBg,
    tertiary = CautionAmber,
    onTertiary = LightOnBg,
    tertiaryContainer = CautionAmberContainer,
    onTertiaryContainer = CautionAmber,
    error = PanicCrimson,
    onError = LightSurface,
    errorContainer = PanicCrimsonContainer,
    onErrorContainer = PanicCrimson,
    background = LightBg,
    onBackground = LightOnBg,
    surface = LightSurface,
    onSurface = LightOnBg,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightMuted,
    outline = LightBorder
)

private val GerehShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Root theme enforcing first-class Persian RTL layout direction, Obsidian Cipher palette,
 * and locally bundled Vazirmatn/JetBrains Mono typography.
 */
@Composable
fun GerehTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) GerehDarkColorScheme else GerehLightColorScheme
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = GerehShapes,
            content = content
        )
    }
}
