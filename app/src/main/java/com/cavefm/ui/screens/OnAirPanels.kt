package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.remaining
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState

/** FIX-07: Demo countdown, active DJ indicator, end-of-demo destination & replay/connect card. */
@Composable
internal fun DemoStatusBanner(
    demoCompleted: Boolean,
    demoRemainingSec: Int,
    activeDemoDj: String?,
    returnSourceLabel: String?,
    onReplayDemo: () -> Unit,
    onChooseMusic: () -> Unit,
) {
    CaveCard {
        if (demoCompleted) {
            Text(stringResource(R.string.demo_finished), color = GlacialCyan, style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onReplayDemo, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stationCopy("Ξαναπαίξε demo", "Replay demo"))
                }
                OutlinedButton(onClick = onChooseMusic, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.choose_music))
                }
            }
        } else {
            val djPart = activeDemoDj?.let { " · DJ: $it" }.orEmpty()
            Text(
                stationCopy(
                    "60″ Offline Demo · απομένουν ${demoRemainingSec}s$djPart",
                    "60s Offline Demo · ${demoRemainingSec}s left$djPart",
                ),
                color = MonitoringEmerald,
                style = MaterialTheme.typography.labelLarge,
            )
            val endInfo =
                if (returnSourceLabel != null) {
                    stationCopy(
                        "Στο τέλος επιστρέφει σε $returnSourceLabel.",
                        "Returns to $returnSourceLabel when finished.",
                    )
                } else {
                    stationCopy(
                        "Στο τέλος μπορείς να επαναλάβεις ή να διαλέξεις μουσική.",
                        "When finished, replay or choose your music.",
                    )
                }
            Text(
                stringResource(R.string.demo_unavailable_reason) + " " + endInfo,
                color = TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** NEW-02: Honest Πριν · Τώρα · Μετά strip separating known next track from DJ break estimate. */
@Composable
internal fun NowBeforeNextStrip(
    state: StationUiState,
    settings: StationSettings,
    progressMs: Long = 0L,
) {
    var explain by rememberSaveable { mutableStateOf(false) }
    val track = state.currentTrack
    val unknownDuration = settings.musicSource == "ICY_STREAM" || (track != null && track.durationMs <= 0L)
    val nextTrackLabel =
        when {
            state.nextTrack != null -> state.nextTrack.name
            unknownDuration -> stationCopy("άγνωστο (ζωντανό stream)", "unknown (live stream)")
            else -> stationCopy("άγνωστο", "unknown")
        }
    val remSec = if (unknownDuration) null else state.remaining(progressMs)
    val djEstimate =
        when {
            state.speaking != null -> stationCopy("DJ στον αέρα", "DJ on air")
            state.armed != null && remSec != null ->
                stationCopy("DJ σε περίπου $remSec″", "DJ in ~${remSec}s")
            else -> stationCopy("επόμενος DJ: άγνωστο", "next DJ: unknown")
        }
    CueStrip(
        stationCopy("Τώρα · ", "Now · ") + (track?.name ?: stringResource(R.string.wait_track)),
        stationCopy("Πριν · ", "Prev · ") + (state.previousTrack?.name ?: "—") +
            "   /   " + stationCopy("Μετά · ", "Next · ") + nextTrackLabel + " · " + djEstimate,
        GlacialCyan,
    ) { explain = !explain }
    if (explain) {
        val src = settings.musicSource.replace('_', ' ')
        Text(
            stationCopy(
                "Το «Πριν» κρατά μόνο το τελευταίο επιβεβαιωμένο κομμάτι της συνεδρίας (λειτουργεί και χωρίς ιστορικό). " +
                    "Το «Μετά» ξεχωρίζει το επόμενο τραγούδι ($src) από την εκτίμηση DJ (μόνο όταν υπάρχει έτοιμο cue).",
                "Previous keeps only this session’s last confirmed song (works with history off). " +
                    "Next separates the next track ($src) from the DJ break estimate (shown only when armed).",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
    }
}

/** NEW-05: Reactive 1/3/5 whole-tracks music-only selector with plurals & timed fallback for streams. */
@Composable
internal fun MusicOnlyTracksBar(
    tracksLeft: Int,
    source: String,
    onStartTracks: ((Int) -> Unit)?,
    onCancelTracks: (() -> Unit)?,
    onStartSleepTimer: ((Int) -> Unit)?,
) {
    val supportsTracks = source == "SPOTIFY" || source == "LOCAL_FOLDER"
    if (tracksLeft > 0) {
        val remText = pluralStringResource(R.plurals.tracks_count, tracksLeft, tracksLeft)
        CueStrip(
            stationCopy("Μόνο μουσική · ακόμα $remText", "Music only · $remText left"),
            stationCopy("Πάτα για ακύρωση · η φωνή επιστρέφει μετά την ολοκλήρωση", "Tap to cancel · voice returns after completion"),
            ArmedAmber,
        ) { onCancelTracks?.invoke() }
    } else if (supportsTracks && onStartTracks != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 5).forEach { n ->
                CaveChip(pluralStringResource(R.plurals.tracks_count, n, n), false) { onStartTracks(n) }
            }
        }
    } else if (!supportsTracks && onStartSleepTimer != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CaveChip(stationCopy("Ήσυχα 15λ (stream)", "15m Quiet (stream)"), false) { onStartSleepTimer(15) }
        }
    }
}

/** FIX-05 & FIX-06: Adaptive Start/Stop, Producer/Listener & first-action controls above the fold. */
@Composable
internal fun PrimaryStationControls(
    running: Boolean,
    producer: Boolean,
    hasTrack: Boolean,
    largeFont: Boolean,
    onToggleProducer: () -> Unit,
    onToggleRun: () -> Unit,
    onToggleKiosk: () -> Unit,
    onSetup: () -> Unit,
    onStartDemo: (() -> Unit)?,
) {
    val startColors =
        androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (running) com.cavefm.ui.theme.BroadcastCrimson else GlacialCyan,
        )
    if (largeFont) {
        androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onToggleRun, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = startColors) {
                Text(stringResource(if (running) R.string.stop_radio else R.string.start_radio))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onToggleProducer, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(if (producer) R.string.hide_console else R.string.console))
                }
                androidx.compose.material3.IconButton(onClick = onToggleKiosk) {
                    androidx.compose.material3.Icon(Icons.Default.Fullscreen, "Kiosk")
                }
            }
        }
    } else {
        val pad =
            androidx.compose.foundation.layout
                .PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onToggleProducer, contentPadding = pad, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(stringResource(if (producer) R.string.hide_console else R.string.console), maxLines = 1)
            }
            Button(
                onClick = onToggleRun,
                contentPadding = pad,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                colors = startColors,
            ) { Text(stringResource(if (running) R.string.stop_radio else R.string.start_radio), maxLines = 2) }
            androidx.compose.material3.IconButton(onClick = onToggleKiosk) {
                androidx.compose.material3.Icon(Icons.Default.Fullscreen, "Kiosk")
            }
        }
    }
    if (!hasTrack && !running) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSetup, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.choose_music)) }
            onStartDemo?.let { demo ->
                OutlinedButton(onClick = demo, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.listen_demo))
                }
            }
        }
    }
}
