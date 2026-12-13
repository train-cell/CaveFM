package com.cavefm.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * Full-Screen AMOLED Kiosk display: giant station identity, ON AIR beacon,
 * active DJ, cover art + track progress with 65% tick, mirrored cave-pool
 * audio meter, and AMOLED ±6dp burn-in drift. Double-tap anywhere to exit.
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
    Box(
        Modifier
            .fillMaxSize()
            .background(AbyssVoid)
            .clickable {
                val now = System.currentTimeMillis()
                if (now - lastTap < 600) vm.toggleKiosk()
                lastTap = now
            }.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().amoledBurnInShift(burnInProtection),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("CAVE FM 108.8", fontSize = 32.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, color = GlacialCyan)
            Text(
                state.phase.name.replace('_', ' '),
                fontSize = 48.sp,
                fontWeight = FontWeight.Black,
                color = phaseColor(state.phase),
            )
            Text(
                state.activePersona?.let { "${it.name.uppercase()} // ${it.subtitle}" }.orEmpty(),
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace,
                color = ArmedAmber,
            )
            state.currentTrack?.let { track ->
                if (!track.albumArtUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = track.albumArtUrl,
                        contentDescription = track.name,
                        modifier = Modifier.size(120.dp).clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
                Text(track.displayName, fontSize = 18.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (track.durationMs > 0) {
                    val liveProgressMs = rememberInterpolatedProgressMs(track)
                    val fraction = (liveProgressMs.toFloat() / track.durationMs).coerceIn(0f, 1f)
                    val trigger = pregenTriggerRatio.coerceIn(0.05f, 0.95f)
                    Box(Modifier.fillMaxWidth(0.85f).height(10.dp)) {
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
                    Row(Modifier.fillMaxWidth(0.85f), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatClock(liveProgressMs), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                        Text(formatClock(track.durationMs), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                    }
                }
            }
            MeterBars(level = level, isOnAir = state.phase == DirectorPhase.ON_AIR, modifier = Modifier.fillMaxWidth(0.85f))
            state.lastQuote?.takeIf { it.isNotBlank() }?.let {
                Text("\"$it\"", fontSize = 16.sp, color = TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Text("Double-tap anywhere to exit Kiosk", fontSize = 11.sp, color = TextMuted.copy(alpha = 0.45f))
        }
    }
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
