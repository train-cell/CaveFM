package com.cavefm.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.formatClock
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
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
            delay(15_000)
            val now = ZonedDateTime.now(tz)
            if (now.minute != time.minute || now.hour != time.hour) time = now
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
    sourceProblem: com.cavefm.music.SourceProblem? = null,
    onRefolder: (() -> Unit)? = null,
    onShortcut: ((String) -> Unit)? = null,
    musicOnlyTracksStart: ((Int) -> Unit)? = null,
    musicOnlyTracksLeft: Int = 0,
    musicOnlyTracksCancel: (() -> Unit)? = null,
    demoCompleted: Boolean = false,
    demoRemainingSec: Int = 0,
    demoReturnSourceLabel: String? = null,
    previousSource: FavoriteSource? = null,
    activeFolderUri: String = "",
    favoriteNotice: String? = null,
    onSelectFavorite: ((FavoriteSource) -> Unit)? = null,
    onSaveCurrentFavorite: ((String) -> Unit)? = null,
    onRenameFavorite: ((Int, String) -> Unit)? = null,
    onDeleteFavorite: ((Int) -> Unit)? = null,
    onUndoSource: (() -> Unit)? = null,
    onWhyNoDj: (() -> Unit)? = null,
    icyFallbackActive: Boolean = false,
    onReturnToStream: (() -> Unit)? = null,
    lastAiredBreakId: String? = null,
    lastAiredVote: String? = null,
    onQuickVote: ((String, String) -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val level by rmsLevel.collectAsStateWithLifecycle(0f)
    val now = stationTime(settings.timezone)
    val time = now.format(DateTimeFormatter.ofPattern("HH:mm  z", java.util.Locale.ENGLISH))
    var producer by rememberSaveable(settings.producerView) { mutableStateOf(settings.producerView) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var listenerShoutoutSheet by rememberSaveable { mutableStateOf(false) }
    val running = state.phase != DirectorPhase.STOPPED
    val isQuiet = quietRemaining() > 0L || musicOnlyTracksLeft > 0
    val liftQuiet: () -> Unit = {
        musicOnlyTracksCancel?.invoke()
        onStartSleepTimer?.invoke(0)
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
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
    if (listenerShoutoutSheet) {
        ShoutoutComposerSheet(vm, state, settings) { listenerShoutoutSheet = false }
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
            offlineStrict = settings.offlineStrict,
            settings = settings,
            isQuiet = isQuiet,
            onLiftQuiet = liftQuiet,
        )
        return
    }
    val track = state.currentTrack
    val progressMs = if (track != null) rememberInterpolatedProgressMs(track) else 0L
    var tint by remember(track?.albumArtUrl) { mutableStateOf(Color(0xFF15283A)) }
    val sky by animateColorAsState(tint, tween(1200), label = "Album")
    val largeFont = LocalDensity.current.fontScale >= 1.5f

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(0f to sky, .64f to Color(0xFF080D14))),
    ) {
        val compactLandscape = maxWidth > maxHeight && maxHeight < 450.dp
        val primaryControls: @Composable () -> Unit = {
            PrimaryStationControls(
                running = running,
                producer = producer,
                hasTrack = track != null,
                largeFont = largeFont,
                onToggleProducer = {
                    val next = !producer
                    producer = next
                    vm.setProducerView(next)
                },
                onToggleRun = { if (running) vm.stopStation() else vm.startStation() },
                onToggleKiosk = vm::toggleKiosk,
                onSetup = onSetup,
                onStartDemo = onStartDemo,
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = if (compactLandscape) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 8.dp else 10.dp),
        ) {
            if (compactLandscape && track == null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AirContent(state, settings, time, level, btSpeakerName, pendingShoutouts, progressMs, { tint = it }, vm::skip, {
                            confirm =
                                true
                        }, vm::playback)
                    }
                    Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        primaryControls()
                    }
                }
            } else {
                AirContent(state, settings, time, level, btSpeakerName, pendingShoutouts, progressMs, { tint = it }, vm::skip, {
                    confirm =
                        true
                }, vm::playback)
                primaryControls()
            }
            if (settings.musicSource == "DEMO" && onStartDemo != null) {
                DemoStatusBanner(demoCompleted, demoRemainingSec, state.speaking?.personaName, demoReturnSourceLabel, onStartDemo, onSetup)
            }
            if (icyFallbackActive && onReturnToStream != null) {
                CueStrip(
                    stationCopy("Εφεδρική τοπική μουσική (το stream έπεσε)", "Backup folder active (stream dropped)"),
                    stationCopy("Πάτα για χειροκίνητη επιστροφή στο stream", "Tap to return to the ICY stream"),
                    ArmedAmber,
                    onReturnToStream,
                )
            }
            sourceProblem?.let { problem ->
                CueStrip(
                    problem.message,
                    if (problem.canRefolder) {
                        stringResource(
                            R.string.reselect_folder,
                        )
                    } else {
                        stationCopy("Έλεγξε τη σύνδεση", "Check connection")
                    },
                    BroadcastCrimson,
                ) { (if (problem.canRefolder) onRefolder else null)?.invoke() ?: onSetup() }
            }
            if (!producer) {
                val badge = if (pendingShoutouts > 0) " · $pendingShoutouts" else ""
                OutlinedButton(
                    onClick = { listenerShoutoutSheet = true },
                    enabled = !state.sending,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.shoutout) + badge) }
            } else {
                BroadcasterStrip(vm, state, personas)
                StudioDeck(vm, state, pendingShoutouts, settings, isQuiet = isQuiet, onLiftQuiet = liftQuiet)
                if (running) PipelineStepperCard(pipeline)
            }
            NowBeforeNextStrip(state, settings, progressMs)
            onQuickVote?.let { vote -> OnAirQuickFeedbackStrip(lastAiredBreakId, lastAiredVote, vote) }
            ShortcutsBarAndDialog(producer, settings, state, isQuiet, vm, onShortcut)
            MusicOnlyTracksBar(musicOnlyTracksLeft, settings.musicSource, musicOnlyTracksStart, musicOnlyTracksCancel, onStartSleepTimer)
            if (onSelectFavorite != null &&
                onSaveCurrentFavorite != null &&
                onRenameFavorite != null &&
                onDeleteFavorite != null &&
                onUndoSource != null
            ) {
                FavoriteSourcesBar(
                    settings,
                    activeFolderUri,
                    previousSource,
                    favoriteNotice,
                    onSelectFavorite,
                    onSaveCurrentFavorite,
                    onRenameFavorite,
                    onDeleteFavorite,
                    onUndoSource,
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaveChip(stringResource(if (state.muted) R.string.voice_unmute else R.string.voice_mute), state.muted, vm::toggleMute)
                if (track == null) CaveChip(stringResource(R.string.open_spotify), false, onOpenSpotify)
                if (!connected) CaveChip("Spotify · System", false, onSetup)
                CaveChip(stringResource(R.string.night_dim), settings.nightDim) { vm.night(!settings.nightDim) }
                CaveChip(stringResource(R.string.classic), false) { vm.classic(true) }
                onStartDemo?.let { CaveChip("60s Demo", settings.musicSource == "DEMO", it) }
                onWhyNoDj?.let { CaveChip(stringResource(R.string.why_no_dj), false, it) }
                onStartSleepTimer?.let { sleep ->
                    val left = quietRemaining()
                    if (left > 0) CaveChip("Quiet · " + formatClock(left * 1000) + " ×", true) { sleep(0) }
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
}
