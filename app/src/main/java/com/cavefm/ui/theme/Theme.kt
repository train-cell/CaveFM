package com.cavefm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

// Underground Pirate Studio Console palette — true-dark AMOLED tokens.
val ObsidianBg = Color(0xFF09090B)
val SurfaceCard = Color(0xFF121216)
val CardBorder = Color(0xFF23232B)
val OnAirCrimson = Color(0xFFFF2A3C)
val ArmedAmber = Color(0xFFF59E0B)
val MonitoringEmerald = Color(0xFF10B981)
val TextPrimary = Color(0xFFF4F4F5)
val TextMuted = Color(0xFF8A8A98)

private val CaveFmDark =
    darkColorScheme(
        primary = OnAirCrimson,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF5D171F),
        onPrimaryContainer = Color(0xFFFFDAD6),
        secondary = ArmedAmber,
        onSecondary = Color(0xFF382600),
        tertiary = MonitoringEmerald,
        onTertiary = Color(0xFF00281C),
        background = ObsidianBg,
        onBackground = TextPrimary,
        surface = SurfaceCard,
        onSurface = TextPrimary,
        surfaceVariant = CardBorder,
        onSurfaceVariant = TextMuted,
        outline = CardBorder,
        error = OnAirCrimson,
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
