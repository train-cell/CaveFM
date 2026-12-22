package com.cavefm.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.formatClock
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Composable internal fun stationTime(zone: String): ZonedDateTime {
    val tz = remember(zone) { ZoneId.of(zone) }
    var time by remember(zone) { mutableStateOf(ZonedDateTime.now(tz)) }
    LaunchedEffect(tz) {
        while (true) {
            time = ZonedDateTime.now(tz)
            delay(1000)
        }
    }
    return time
}

@Composable fun OnAirScreen(
    vm: StationViewModel,
    rmsLevel: Flow<Float>,
    personas: List<DjPersona>,
    btSpeakerName: String?,
    settings: StationSettings,
    connected: Boolean,
    pendingShoutouts: Int,
    onOpenSpotify: () -> Unit,
    onSetup: () -> Unit,
    onSelectMood: ((com.cavefm.radio.StationMoodPreset) -> Unit)? = null,
    onUndoMood: (() -> Unit)? = null,
    quietRemaining: () -> Long = { 0L },
    pipeline: com.cavefm.radio.PipelineStepperState = com.cavefm.radio.PipelineStepperState(),
    onStartSleepTimer: ((Int) -> Unit)? = null,
    onStartDemo: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val level by rmsLevel.collectAsStateWithLifecycle(0f)
    val now = stationTime(settings.timezone)
    val time = now.format(DateTimeFormatter.ofPattern("HH:mm  z", java.util.Locale.ENGLISH))
    var console by rememberSaveable { mutableStateOf(true) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = {
                confirm = false
            },
            title = { Text(stringResource(R.string.confirm_route)) },
            text = { Text(stringResource(R.string.route_detail)) },
            confirmButton = {
                Button(onClick = {
                    vm.confirmOutput()
                    confirm = false
                }) { Text(stringResource(R.string.resume_action)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel_action)) } },
        )
    }
    if (state.kiosk) {
        KioskDisplay(vm, state, level, settings, now.hour, time) { confirm = true }
        return
    }
    if (settings.classic && !state.outputLost) {
        ClassicAir(
            vm,
            rmsLevel,
            personas,
            btSpeakerName,
            settings.stationName + " " + settings.frequency,
            settings.formatClock.pregenTriggerRatio,
            pendingShoutouts,
            onOpenSpotify,
            settings.musicSource,
        )
        return
    }
    val track = state.currentTrack
    var tint by remember(track?.albumArtUrl) { mutableStateOf(Color(0xFF15283A)) }
    val sky by animateColorAsState(tint, tween(1200), label = "Album")
    val running = state.phase != DirectorPhase.STOPPED
    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(0f to sky, .64f to Color(0xFF080D14)),
            ).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AirContent(
            state,
            settings,
            time,
            level,
            btSpeakerName,
            pendingShoutouts,
            if (track != null)rememberInterpolatedProgressMs(track)else 0L,
            { tint = it },
            vm::skip,
            { confirm = true },
            vm::playback,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                console = !console
            }, modifier = Modifier.weight(1f)) { Text(stringResource(if (console)R.string.hide_console else R.string.console)) }
            Button(
                onClick = {
                    if (running)vm.stopStation()else vm.startStation()
                },
                modifier =
                    Modifier.weight(
                        1f,
                    ),
                colors = ButtonDefaults.buttonColors(containerColor = if (running)BroadcastCrimson else GlacialCyan),
            ) {
                Text(stringResource(if (running)R.string.stop_radio else R.string.start_radio))
            }
            IconButton(onClick = vm::toggleKiosk) { Icon(Icons.Default.Fullscreen, "Kiosk") }
        }
        if (console) {
            BroadcasterStrip(vm, state, personas)
            StudioDeck(vm, state, pendingShoutouts)
            if (running) PipelineStepperCard(pipeline)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CaveChip(
                stringResource(if (state.muted)R.string.voice_unmute else R.string.voice_mute),
                state.muted,
                vm::toggleMute,
            )
            if (track ==
                null
            ) {
                CaveChip(
                    stringResource(R.string.open_spotify),
                    false,
                    onOpenSpotify,
                )
            }
            if (!connected)CaveChip("Spotify · System", false, onSetup)
            CaveChip(stringResource(R.string.night_dim), settings.nightDim) { vm.night(!settings.nightDim) }
            CaveChip(stringResource(R.string.classic), false) { vm.classic(true) }
            onStartDemo?.let { CaveChip("60s Demo", settings.musicSource == "DEMO", it) }
            onStartSleepTimer?.let { sleep ->
                val left = quietRemaining()
                if (left > 0)CaveChip("Quiet · " + formatClock(left * 1000) + " ×", true) { sleep(0) }

                listOf(15, 30, 60).forEach { m -> CaveChip("${m}m Quiet", false) { sleep(m) } }
            }
        }
        onSelectMood?.let { pickMood ->
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onUndoMood?.let { undo -> CaveChip(stationCopy("Αναίρεση αλλαγής", "Undo mood"), false, undo) }
                com.cavefm.radio.StationMoodPreset.entries.forEach { preset ->
                    CaveChip(preset.title, settings.activeMoodPreset == preset.name) { pickMood(preset) }
                }
            }
        }
    }
}
