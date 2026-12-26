package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.AirMode
import com.cavefm.ui.formatClock
import com.cavefm.ui.mode
import com.cavefm.ui.remaining
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState

@Composable internal fun AirContent(
    state: StationUiState,
    settings: StationSettings,
    time: String,
    level: Float,
    btSpeakerName: String?,
    pendingShoutouts: Int,
    progress: Long,
    onTint: (Color) -> Unit = {},
    onSkip: () -> Unit = {},
    onRoute: () -> Unit = {},
    onMusic: (com.cavefm.music.PlaybackCommand) -> Unit = {},
) {
    val track = state.currentTrack
    StageHeader(settings, state, time)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 580.dp
        val compact = maxWidth < 340.dp
        val visual: @Composable (Modifier) -> Unit = { modifier ->
            StageVisual(
                state,
                level,
                modifier.aspectRatio(
                    when {
                        wide -> 2.4f
                        state.speaking != null || state.outputLost -> 3.5f
                        compact -> 2.8f
                        else -> 2.2f
                    },
                ),
                offlineStrict = settings.offlineStrict,
            ) {
                onTint(it)
            }
        }
        val details: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StageTitle(state, settings)
                if (track != null && !state.outputLost && state.speaking == null) ProgressRail(track, progress)
                if (!state.outputLost && state.speaking == null && (track != null || state.phase != DirectorPhase.STOPPED)) {
                    MusicControls(state, settings.musicSource, send = onMusic)
                }
                state.speaking?.let { cue ->
                    Text("«" + cue.transcript + "»", maxLines = 4, overflow = TextOverflow.Ellipsis)
                    OutlinedButton(onClick = onSkip) { Text(stringResource(R.string.skip_break)) }
                }
                NextCue(state, progress, settings, pendingShoutouts) { onRoute() }
            }
        }
        val hasVisual = track != null || state.speaking != null || state.outputLost
        if (wide && hasVisual) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                visual(Modifier.weight(.75f))
                Column(Modifier.weight(1.25f)) { details() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasVisual) {
                    visual(Modifier.fillMaxWidth())
                }
                details()
            }
        }
    }
    HorizontalDivider(color = StoneBorderDark)
    Text(
        (
            if (state.outputLost) {
                stringResource(
                    R.string.no_output,
                )
            } else {
                btSpeakerName ?: stringResource(R.string.phone_audio)
            }
        ) + "    /    " + settings.musicSource.replace('_', ' '),
        style = MaterialTheme.typography.labelMedium,
        color = TextMuted,
    )
}

@Composable internal fun NextCue(
    state: StationUiState,
    progress: Long,
    settings: StationSettings,
    count: Int,
    onRoute: () -> Unit,
) {
    var expand by rememberSaveable { mutableStateOf(false) }
    val cue = state.armed
    val seconds = state.remaining(progress)
    val title =
        when {
            state.outputLost -> stringResource(R.string.confirm_route)
            state.muted -> stringResource(R.string.music_only)
            state.mode() == AirMode.LOCAL -> stringResource(R.string.queue_wait)
            state.speaking != null ->
                stringResource(R.string.next_track) + " · " +
                    (state.nextTrack?.name ?: state.currentTrack?.name ?: "—")
            cue != null && seconds != null -> cue.personaName + " " + stringResource(R.string.about_time, seconds)
            state.phase == DirectorPhase.PRE_GENERATING -> stringResource(R.string.preparing_cue)
            state.currentTrack == null -> stringResource(R.string.source_missing)
            state.currentTrack.isPlaying == false -> stringResource(R.string.paused_music)
            else -> stringResource(R.string.next_cue)
        }
    val detail =
        when {
            state.outputLost || state.muted -> stringResource(R.string.queue_count) + " · $count"
            state.mode() == AirMode.LOCAL -> stringResource(R.string.failed_render)
            state.speaking?.segmentType == SegmentType.LISTENER_SHOUTOUT -> stringResource(R.string.now_dedication)
            state.speaking != null -> segmentName(state.speaking.segmentType)
            cue != null && seconds != null && cue.segmentType == SegmentType.LISTENER_SHOUTOUT -> stringResource(R.string.queued_transition)
            cue != null && seconds != null -> segmentName(cue.segmentType) + " · " + stringResource(R.string.ready_cue)
            else -> state.nextTrack?.displayName ?: stringResource(R.string.auto_cue)
        }
    CueStrip(
        title,
        detail,
        if (cue != null &&
            seconds != null
        ) {
            MonitoringEmerald
        } else {
            state.mode().tint
        },
    ) { if (state.outputLost)onRoute() else expand = !expand }
    if (expand) {
        Text(stringResource(R.string.cue_explain) + " · " + phaseLabel(state.phase), fontWeight = FontWeight.Bold)
        val cfg = settings.formatClock
        Text(
            "DJ · ${cfg.djBreakMinTracks}–${cfg.djBreakMaxTracks}   /   " + stringResource(R.string.preparation) + " · " +
                if (cfg.adaptiveDeadline)"p95" else (cfg.pregenTriggerRatio * 100).toInt().toString() + "%",
            style = MaterialTheme.typography.labelMedium,
        )
        state.lastFailure?.let { Text(stringResource(R.string.reason) + " · " + it, color = ArmedAmber) }
    }
}

@Composable internal fun segmentName(segment: SegmentType) =
    stringResource(
        when (segment) {
            SegmentType.STINGER -> R.string.stinger
            SegmentType.CALLER_BIT -> R.string.caller_bit
            SegmentType.TRACK_BRIDGE -> R.string.track_bridge
            SegmentType.NEWS_BULLETIN -> R.string.news_bulletin
            SegmentType.SHIFT_HANDOVER -> R.string.handover
            SegmentType.TIME_WEATHER -> R.string.weather
            SegmentType.PARODY_SKIT -> R.string.skit
            SegmentType.LISTENER_SHOUTOUT -> R.string.shoutout
            SegmentType.OFFLINE_FALLBACK -> R.string.local_clip
        },
    )
