package com.cavefm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

// Subterranean Cavern × Underground Studio AMOLED palette.
val AbyssVoid = Color(0xFF06090E)
val CavernNavyDeep = Color(0xFF0B1320)
val CavernBlueMid = Color(0xFF122036)
val BasaltSurface = Color(0xFF111722)
val MineralGraphite = Color(0xFF182130)
val WetSlateSurface = Color(0xFF202C40)
val StoneBorderDark = Color(0xFF1E293B)
val StoneSpecularRim = Color(0x524C6488)
val CavernCobalt = Color(0xFF2563EB)
val GlacialCyan = Color(0xFF38BDF8)
val BioluminescentTeal = Color(0xFF14B8A6)
val BroadcastCrimson = Color(0xFFF43F5E)
val LimestonePrimary = Color(0xFFEEF4FA)
val SlateSecondary = Color(0xFF94A3B8)
val MineralMuted = Color(0xFF5B6B82)

// Semantic aliases preserved across screens & components.
val ObsidianBg = AbyssVoid
val SurfaceCard = BasaltSurface
val CardBorder = StoneBorderDark
val OnAirCrimson = BroadcastCrimson
val ArmedAmber = Color(0xFFF59E0B)
val MonitoringEmerald = BioluminescentTeal
val TextPrimary = LimestonePrimary
val TextMuted = SlateSecondary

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
        primary = CavernCobalt,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF1E3A8A),
        onPrimaryContainer = Color(0xFFDBEAFE),
        secondary = GlacialCyan,
        onSecondary = Color(0xFF06202E),
        tertiary = BioluminescentTeal,
        onTertiary = Color(0xFF002824),
        background = AbyssVoid,
        onBackground = LimestonePrimary,
        surface = BasaltSurface,
        onSurface = LimestonePrimary,
        surfaceVariant = MineralGraphite,
        onSurfaceVariant = SlateSecondary,
        outline = StoneBorderDark,
        error = BroadcastCrimson,
        onError = Color.White,
    )

/** Monospace stack for frequencies, timestamps, latencies and meters. */
val CaveFmMono: FontFamily = FontFamily.Monospace

@Composable
fun CaveFmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CaveFmDark,
        content = content,
    )
}
