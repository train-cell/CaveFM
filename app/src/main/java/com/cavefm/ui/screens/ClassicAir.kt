package com.cavefm.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.MeterBars
import com.cavefm.ui.components.StatePill
import com.cavefm.ui.formatClock
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.theme.shiftAtmosphereTint
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** Main On-Air console: transport header, now playing, cave-pool meter, DJ strip, deck. */
@Composable
fun ClassicAir(
    vm: StationViewModel,
    rmsLevel: Flow<Float>,
    personas: List<DjPersona>,
    btSpeakerName: String? = null,
    stationLabel: String,
    pregenTriggerRatio: Float = 0.65f,
    pendingShoutouts: Int = 0,
    onOpenSpotify: () -> Unit = {},
    source: String = "SPOTIFY",
) {
    val state by vm.state.collectAsState()
    val level by rmsLevel.collectAsState(initial = 0f)

    val aura by animateColorAsState(
        targetValue = shiftAtmosphereTint(state.activePersona?.name),
        animationSpec = tween(900),
        label = "shiftAura",
    )
    val backdrop = Brush.verticalGradient(listOf(aura.copy(alpha = 0.55f), AbyssVoid))
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(backdrop)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TransportHeader(vm, state, btSpeakerName, stationLabel)
        TextButton(onClick = { vm.classic(false) }) {
            Text(
                androidx.compose.ui.res
                    .stringResource(com.cavefm.R.string.new_view),
            )
        }
        NowPlayingCard(state, pregenTriggerRatio, onOpenSpotify)
        MusicControls(state, source, vm::skip, vm::playback)
        CaveCard {
            val musicPlaying = state.currentTrack?.isPlaying == true
            val djSpeaking = state.phase == DirectorPhase.ON_AIR || level > 0.015f
            val armed = state.armed
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("LIVE SIGNAL", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                when {
                    djSpeaking -> StatePill("MIC ON AIR", active = true, activeColor = BroadcastCrimson)
                    armed != null ->
                        StatePill("ARMED: ${armed.segmentType.name.replace('_', ' ')}", active = true, activeColor = ArmedAmber)
                    musicPlaying -> StatePill("MUSIC LIVE", active = true, activeColor = MonitoringEmerald)
                }
            }
            MeterBars(level = level, isOnAir = state.phase == DirectorPhase.ON_AIR, isMusicPlaying = musicPlaying)
            state.lastQuote?.takeIf { it.isNotBlank() }?.let { quote ->
                Text("\"$quote\"", fontSize = 13.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        BroadcasterStrip(vm, state, personas)
        StudioDeck(vm, state, pendingShoutouts)
    }
}

@Composable
private fun TransportHeader(
    vm: StationViewModel,
    state: StationUiState,
    btSpeakerName: String?,
    stationLabel: String,
) {
    val running = state.phase != DirectorPhase.STOPPED
    val pulse = rememberInfiniteTransition(label = "beacon")
    val beaconAlpha by pulse.animateFloat(
        initialValue = if (state.phase == DirectorPhase.ON_AIR) 1f else 0.85f,
        targetValue = if (state.phase == DirectorPhase.ON_AIR) 0.4f else 0.85f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "beaconAlpha",
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stationLabel, fontWeight = FontWeight.Black, fontSize = 22.sp, letterSpacing = 1.sp)
            Text(
                phaseLabel(state.phase),
                fontFamily = FontFamily.Monospace,
                color = phaseColor(state.phase).copy(alpha = beaconAlpha),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
            )
        }
        IconButtonCircle(onClick = vm::toggleKiosk) { Icon(Icons.Default.Fullscreen, "Kiosk") }
        Button(
            onClick = { if (running) vm.stopStation() else vm.startStation() },
            colors = ButtonDefaults.buttonColors(containerColor = if (running) BroadcastCrimson else CavernCobalt),
        ) { Text(if (running) "STOP" else "START") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = vm::toggleMute) {
            Text(
                if (state.muted) "AI BREAKS: MUTED" else "AI BREAKS: LIVE",
                color = if (state.muted) ArmedAmber else MonitoringEmerald,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                Icons.Default.BluetoothAudio,
                null,
                tint = if (btSpeakerName != null) MonitoringEmerald else TextMuted,
                modifier = Modifier.size(16.dp),
            )
            Text(btSpeakerName ?: "No BT", fontSize = 12.sp, color = if (btSpeakerName != null) MonitoringEmerald else TextMuted)
        }
    }
}

@Composable
private fun IconButtonCircle(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun NowPlayingCard(
    state: StationUiState,
    pregenTriggerRatio: Float,
    onOpenSpotify: () -> Unit,
) {
    val track = state.currentTrack
    CaveCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (!track?.albumArtUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = track?.albumArtUrl,
                        contentDescription = track?.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(Icons.Default.MusicNote, null, tint = TextMuted)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    track?.name ?: "Waiting for Spotify playback…",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track?.artist ?: "Start any track or pick a playlist",
                    color = TextMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track == null) {
            TextButton(onClick = onOpenSpotify) { Text("Open Spotify") }
        }
        if (track != null && track.durationMs > 0) {
            val liveProgressMs = rememberInterpolatedProgressMs(track)
            val fraction = (liveProgressMs.toFloat() / track.durationMs).coerceIn(0f, 1f)
            val trigger = pregenTriggerRatio.coerceIn(0.05f, 0.95f)
            Box(Modifier.fillMaxWidth().height(12.dp)) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).align(Alignment.CenterStart),
                    color = GlacialCyan,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Box(Modifier.fillMaxWidth(trigger).height(12.dp).align(Alignment.CenterStart), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.width(2.dp).height(12.dp).background(if (fraction >= trigger) MonitoringEmerald else ArmedAmber))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatClock(liveProgressMs), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMuted)
                Text("PRE-GEN ${(trigger * 100).toInt()}%", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = GlacialCyan)
                Text(formatClock(track.durationMs), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMuted)
            }
        }
        state.nextTrack?.let {
            Text("UP NEXT: ${it.displayName}", fontSize = 12.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Smooth 250 ms client-side progress interpolation between 4 s Spotify polls. */
@Composable
internal fun rememberInterpolatedProgressMs(track: com.cavefm.domain.model.TrackInfo): Long {
    var progress by remember(track.id, track.progressMs) { mutableLongStateOf(track.progressMs) }
    LaunchedEffect(track.id, track.progressMs, track.isPlaying) {
        progress = track.progressMs
        if (!track.isPlaying) return@LaunchedEffect
        while (progress < track.durationMs) {
            delay(250L)
            progress = (progress + 250L).coerceAtMost(track.durationMs)
        }
    }
    return progress
}
