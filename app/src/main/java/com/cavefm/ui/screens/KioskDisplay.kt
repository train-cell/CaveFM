package com.cavefm.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.ui.components.MeterBars
import com.cavefm.ui.formatClock
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.theme.amoledBurnInShift
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel

/**
 * Full-Screen AMOLED Kiosk display: studio header, single-line pulsing phase
 * beacon, active DJ, large cover art + track progress with 65% tick, mirrored
 * cave-pool audio meter, and AMOLED ±6dp burn-in drift. Double-tap to exit.
 */
@Composable
fun KioskDisplay(
    vm: StationViewModel,
    state: StationUiState,
    level: Float,
    pregenTriggerRatio: Float = 0.65f,
    burnInProtection: Boolean = true,
) {
    var lastTap by remember { mutableLongStateOf(0L) }
    val pulse = rememberInfiniteTransition(label = "kioskPulse")
    val shouldPulse = state.phase == DirectorPhase.ON_AIR || state.phase == DirectorPhase.PRE_GENERATING
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (shouldPulse) 0.25f else 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "kioskDotAlpha",
    )
    val accent = phaseColor(state.phase)

    Box(
        Modifier
            .fillMaxSize()
            .background(AbyssVoid)
            .clickable {
                val now = System.currentTimeMillis()
                if (now - lastTap < 600) vm.toggleKiosk()
                lastTap = now
            }.padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .amoledBurnInShift(burnInProtection),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "CAVE FM 108.8",
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 3.sp,
                color = GlacialCyan,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            Row(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.5.dp, accent.copy(alpha = 0.65f), CircleShape)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(accent.copy(alpha = dotAlpha)))
                Text(
                    phaseLabel(state.phase),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.5.sp,
                    color = accent,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            state.activePersona?.let { persona ->
                Text(
                    "${persona.name.uppercase()} // ${persona.subtitle}",
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ArmedAmber,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.currentTrack?.let { track ->
                Box(
                    Modifier
                        .size(180.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.MusicNote, null, tint = TextMuted, modifier = Modifier.size(48.dp))
                    if (!track.albumArtUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = track.albumArtUrl,
                            contentDescription = track.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        track.name,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        track.artist,
                        fontSize = 14.sp,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                if (track.durationMs > 0) {
                    val liveProgressMs = rememberInterpolatedProgressMs(track)
                    val fraction = (liveProgressMs.toFloat() / track.durationMs).coerceIn(0f, 1f)
                    val trigger = pregenTriggerRatio.coerceIn(0.05f, 0.95f)
                    Box(Modifier.fillMaxWidth(0.88f).height(10.dp)) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(5.dp).align(Alignment.CenterStart),
                            color = GlacialCyan,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Box(
                            Modifier.fillMaxWidth(trigger).height(10.dp).align(Alignment.CenterStart),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Box(Modifier.width(2.dp).height(10.dp).background(ArmedAmber))
                        }
                    }
                    Row(Modifier.fillMaxWidth(0.88f), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatClock(liveProgressMs), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                        Text(formatClock(track.durationMs), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                    }
                }
            }
            MeterBars(
                level = level,
                isOnAir = state.phase == DirectorPhase.ON_AIR,
                isMusicPlaying = state.currentTrack?.isPlaying == true,
                modifier = Modifier.fillMaxWidth(0.88f),
            )
            state.lastQuote?.takeIf { it.isNotBlank() }?.let {
                Text(
                    "\"$it\"",
                    fontSize = 14.sp,
                    color = TextMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text("Double-tap anywhere to exit Kiosk", fontSize = 11.sp, color = TextMuted.copy(alpha = 0.45f))
        }
    }
}

/** Crisp single-line broadcast label for each director phase (never wraps mid-word). */
fun phaseLabel(phase: DirectorPhase): String =
    when (phase) {
        DirectorPhase.ON_AIR -> "ON AIR"
        DirectorPhase.ARMED -> "ARMED"
        DirectorPhase.PRE_GENERATING -> "PRE-GEN"
        DirectorPhase.MONITORING -> "MONITORING"
        DirectorPhase.STOPPED -> "STANDBY"
    }

/** Phase -> beacon color mapping shared by the console and the kiosk. */
fun phaseColor(phase: DirectorPhase): Color =
    when (phase) {
        DirectorPhase.ON_AIR -> BroadcastCrimson
        DirectorPhase.ARMED -> ArmedAmber
        DirectorPhase.PRE_GENERATING -> GlacialCyan
        DirectorPhase.MONITORING -> MonitoringEmerald
        DirectorPhase.STOPPED -> TextMuted
    }
