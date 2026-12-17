package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class DeskDiveSemanticColors(
    val hudBackground: Color,
    val hudRim: Color,
    val hudInput: Color,
    val hudInk: Color,
    val hudMuted: Color,
    val hudCancelBg: Color,
    val glassGlow: Color,
    val glassLine: Color,
    val softShadow: Color,
    val runningOrb: Color,
    val listeningOrb: Color,
    val reviewOrb: Color,
    val readyOrb: Color,
    val terminatedOrb: Color,
    val stopCrimson: Color,
    val vermilion: Color,
    val codeSurface: Color,
    val codeInk: Color
)

private val DefaultSemanticColors = DeskDiveSemanticColors(
    hudBackground = HudDarkBg,
    hudRim = HudRim,
    hudInput = HudInputBg,
    hudInk = LimestoneBg,
    hudMuted = MutedStone,
    hudCancelBg = HudCancelBg,
    glassGlow = GlassGlow,
    glassLine = GlassLine,
    softShadow = SoftShadow,
    runningOrb = EmeraldRun,
    listeningOrb = Vermilion,
    reviewOrb = AmberReview,
    readyOrb = ReadyIvory,
    terminatedOrb = TerminatedGray,
    stopCrimson = CrimsonStop,
    vermilion = Vermilion,
    codeSurface = HudDarkBg,
    codeInk = LimestoneBg
)

val LocalDeskDiveColors = staticCompositionLocalOf { DefaultSemanticColors }

private val LightColorScheme = lightColorScheme(
    primary = VermilionDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD0),
    onPrimaryContainer = Color(0xFF3A0B00),
    secondary = ObsidianInk,
    onSecondary = LimestoneBg,
    secondaryContainer = LimestoneAlt,
    onSecondaryContainer = ObsidianInk,
    tertiary = EmeraldRun,
    onTertiary = Color.White,
    background = LimestoneBg,
    onBackground = ObsidianInk,
    surface = LimestoneSurface,
    onSurface = ObsidianInk,
    surfaceVariant = LimestoneAlt,
    onSurfaceVariant = MutedTextLight,
    outline = LimestoneBorder,
    outlineVariant = Color(0xFFE4DDD0),
    error = CrimsonStop,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = Vermilion,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF5C1B09),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = LimestoneBg,
    onSecondary = ObsidianInk,
    secondaryContainer = HudDarkSurface,
    onSecondaryContainer = LimestoneBg,
    tertiary = EmeraldRun,
    onTertiary = ObsidianInk,
    background = ObsidianInk,
    onBackground = LimestoneBg,
    surface = HudDarkBg,
    onSurface = LimestoneBg,
    surfaceVariant = HudDarkSurface,
    onSurfaceVariant = MutedStone,
    outline = HudRim,
    outlineVariant = Color(0xFF23252B),
    error = CrimsonStop,
    onError = Color.White
)

private val DeskDiveShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun DeskDiveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    CompositionLocalProvider(LocalDeskDiveColors provides DefaultSemanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DeskDiveTypography,
            shapes = DeskDiveShapes,
            content = content
        )
    }
}
