package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PresencaDarkColorScheme = darkColorScheme(
    primary = SpectralBlue,
    onPrimary = ObsidianBg,
    primaryContainer = SpectralBlueDim,
    onPrimaryContainer = PaleIce,
    secondary = TorchAmber,
    onSecondary = ObsidianBg,
    secondaryContainer = SlateCardElevated,
    onSecondaryContainer = BoneWhite,
    tertiary = SignalSafe,
    onTertiary = ObsidianBg,
    tertiaryContainer = SignalSafeContainer,
    onTertiaryContainer = BoneWhite,
    background = ObsidianBg,
    onBackground = BoneWhite,
    surface = AbyssSurface,
    onSurface = BoneWhite,
    surfaceVariant = SlateCard,
    onSurfaceVariant = MistSecondary,
    surfaceContainerLowest = PitchBlack,
    surfaceContainerLow = ObsidianBg,
    surfaceContainer = AbyssSurface,
    surfaceContainerHigh = SlateCard,
    surfaceContainerHighest = SlateCardElevated,
    outline = HairlineBorder,
    outlineVariant = HairlineBorder.copy(alpha = 0.6f),
    error = DangerCrimson,
    onError = BoneWhite,
    errorContainer = DangerContainer,
    onErrorContainer = BoneWhite,
)

private val PresencaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PresencaOcultaTheme(content: @Composable () -> Unit) {
    // Deliberately always dark to protect night-adapted eyes before entering pitch-black immersion
    MaterialTheme(
        colorScheme = PresencaDarkColorScheme,
        typography = PresencaTypography,
        shapes = PresencaShapes,
        content = content,
    )
}
