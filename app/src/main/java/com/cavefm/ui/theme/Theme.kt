package com.cavefm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

// Subterranean Cavern × Underground Studio AMOLED palette.
val AbyssVoid = Color(0xFF0B0F14)
val CavernNavyDeep = Color(0xFF0B1320)
val CavernBlueMid = Color(0xFF122036)
val BasaltSurface = Color(0xFF101822)
val MineralGraphite = Color(0xFF182130)
val WetSlateSurface = Color(0xFF202C40)
val StoneBorderDark = Color(0xFF2A3848)
val StoneSpecularRim = Color(0x524C6488)
val CavernCobalt = Color(0xFF2563EB)
val GlacialCyan = Color(0xFF76DCFF)
val BioluminescentTeal = Color(0xFF14B8A6)
val BroadcastCrimson = Color(0xFFFF91A4)
val LimestonePrimary = Color(0xFFEDF4FA)
val TextMuted = Color(0xFFA9BACB)
val MineralMuted = Color(0xFF5B6B82)

val ArmedAmber = Color(0xFFFFCB88)
val MonitoringEmerald = Color(0xFFD8F999)

/** Subtle radial backlight tint per active broadcaster shift. */
fun shiftAtmosphereTint(personaName: String?): Color =
    when (personaName?.lowercase()) {
        "static" -> Color(0xFF1A2E47)
        "vex" -> Color(0xFF112A5C)
        "echo" -> Color(0xFF0E3B4A)
        else -> CavernBlueMid
    }

private val CaveFmDark =
    darkColorScheme(
        primary = GlacialCyan,
        onPrimary = Color(0xFF08222D),
        primaryContainer = Color(0xFF1E3A8A),
        onPrimaryContainer = Color(0xFFDBEAFE),
        secondary = GlacialCyan,
        secondaryContainer = Color(0xFF163F51),
        onSecondaryContainer = GlacialCyan,
        onSecondary = Color(0xFF06202E),
        tertiary = BioluminescentTeal,
        onTertiary = Color(0xFF002824),
        background = AbyssVoid,
        onBackground = LimestonePrimary,
        surface = BasaltSurface,
        onSurface = LimestonePrimary,
        surfaceVariant = MineralGraphite,
        onSurfaceVariant = TextMuted,
        outline = StoneBorderDark,
        error = BroadcastCrimson,
        onError = AbyssVoid,
    )

/** Monospace stack for frequencies, timestamps, latencies and meters. */
val CaveFmMono: FontFamily = FontFamily.Monospace

private val base = androidx.compose.material3.Typography()
val CaveFmTypography =
    androidx.compose.material3.Typography(
        headlineLarge = base.headlineLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        labelMedium = base.labelMedium.copy(fontFamily = CaveFmMono, fontFeatureSettings = "tnum"),
        labelSmall = base.labelSmall.copy(fontFamily = CaveFmMono, fontFeatureSettings = "tnum"),
        bodySmall = base.bodySmall.copy(fontFeatureSettings = "tnum"),
        bodyLarge = base.bodyLarge.copy(fontFeatureSettings = "tnum"),
        displaySmall = base.displaySmall.copy(fontFamily = CaveFmMono, fontFeatureSettings = "tnum"),
    )

@Composable
fun CaveFmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CaveFmDark,
        typography = CaveFmTypography,
        content = {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides LimestonePrimary,
                content = content,
            )
        },
    )
}
