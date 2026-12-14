package com.cavefm.ui.components

import android.media.AudioManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * Mirrored cave-pool Canvas spectrum visualizer reactive to BOTH:
 * 1) Live broadcaster voice PCM RMS (`BroadcastCrimson` studio mic glow), and
 * 2) Active music playback (instant `AudioManager.isMusicActive` + Spotify state
 *    driving an organic multi-band spectrum in `GlacialCyan` / `MonitoringEmerald`).
 */
@Composable
fun MeterBars(
    level: Float,
    modifier: Modifier = Modifier,
    isOnAir: Boolean = false,
    isMusicPlaying: Boolean = false,
    label: String = "Audio level",
) {
    val context = LocalContext.current
    var systemMusicActive by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        val am = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
        while (true) {
            systemMusicActive = runCatching { am?.isMusicActive == true }.getOrDefault(false)
            delay(350L)
        }
    }

    val voiceActive = isOnAir || level > 0.015f
    val musicActive = !voiceActive && (isMusicPlaying || systemMusicActive)
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(voiceActive, musicActive) {
        if (!voiceActive && !musicActive) return@LaunchedEffect
        while (true) {
            phase += if (voiceActive) 0.24f else 0.17f
            if (phase > 6283f) phase = 0f
            delay(33L)
        }
    }

    val clamped = level.coerceIn(0f, 1f)
    val accent by animateColorAsState(
        targetValue =
            when {
                voiceActive -> BroadcastCrimson
                musicActive -> GlacialCyan
                else -> GlacialCyan
            },
        animationSpec = tween(250),
        label = "meterAccent",
    )
    val effectiveLevel =
        if (voiceActive) {
            maxOf(clamped, 0.14f)
        } else if (musicActive) {
            0.58f
        } else {
            0f
        }

    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(64.dp)
                .semantics { contentDescription = "$label ${(effectiveLevel * 100).toInt()} percent" },
    ) {
        val bars = 32
        val gap = 4f
        val barWidth = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(2f)
        val waterline = size.height * 0.68f
        val maxUpper = waterline - 4f
        val maxReflect = size.height - waterline - 4f
        for (i in 0 until bars) {
            val centerNorm = 1f - abs((i - (bars - 1) / 2f) / (bars / 2f))
            val energy =
                when {
                    voiceActive -> {
                        val shape = 0.30f + 0.70f * centerNorm
                        val ripple = 0.70f + 0.30f * sin(i * 0.75f + phase + clamped * 10f)
                        (maxOf(clamped, 0.16f) * shape * ripple).coerceIn(0.08f, 1f)
                    }
                    musicActive -> {
                        val bassPulse = 0.52f + 0.48f * sin(phase * 1.15f)
                        val midGroove = 0.50f + 0.50f * sin(i * 0.55f - phase * 1.8f)
                        val shimmer = 0.55f + 0.45f * sin(i * 1.35f + phase * 2.6f)
                        val envelope = 0.28f + 0.72f * centerNorm
                        ((0.26f + 0.38f * bassPulse + 0.22f * midGroove + 0.14f * shimmer) * envelope).coerceIn(0.10f, 0.92f)
                    }
                    else -> 0.06f
                }
            val x = i * (barWidth + gap)
            val h = maxUpper * energy
            val barColor =
                when {
                    voiceActive && energy > 0.85f -> Color.White
                    musicActive && energy > 0.72f -> MonitoringEmerald
                    else -> accent
                }
            val activeAlpha = if (voiceActive || musicActive) 0.92f else 0.24f
            drawRoundRect(
                color = barColor.copy(alpha = activeAlpha),
                topLeft = Offset(x, waterline - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
            val rh = maxReflect * energy * 0.75f
            drawRoundRect(
                brush =
                    Brush.verticalGradient(
                        listOf(barColor.copy(alpha = activeAlpha * 0.28f), Color.Transparent),
                        waterline,
                        waterline + rh,
                    ),
                topLeft = Offset(x, waterline + 2f),
                size = Size(barWidth, rh),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
