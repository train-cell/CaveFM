package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.ui.components.AlbumWindow
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState

/** FIX-18: classic skin now-playing card with album art, progress bar & honest localized phase. */
@Composable
internal fun NowPlayingCard(
    state: StationUiState,
    pregenTriggerRatio: Float = 0f,
    onOpenSpotify: () -> Unit = {},
    offlineStrict: Boolean = false,
) {
    val track = state.currentTrack
    val progress = if (track != null) rememberInterpolatedProgressMs(track) else 0L
    CaveCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumWindow(
                url = track?.albumArtUrl,
                modifier = Modifier.size(64.dp),
                offlineStrict = offlineStrict,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    track?.name ?: stringResource(R.string.wait_track),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = GlacialCyan,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                track?.artist?.let {
                    Text(it, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val statusLabel =
                    when {
                        state.muted -> stringResource(R.string.voice_muted_short)
                        state.phase == DirectorPhase.ON_AIR -> stringResource(R.string.voice_on_air_now)
                        state.phase == DirectorPhase.STOPPED -> stringResource(R.string.standby)
                        else -> stringResource(R.string.voice_ready)
                    }
                val statusColor =
                    when {
                        state.muted -> ArmedAmber
                        state.phase == DirectorPhase.ON_AIR -> BroadcastCrimson
                        state.phase == DirectorPhase.STOPPED -> TextMuted
                        else -> MonitoringEmerald
                    }
                Text(statusLabel, Modifier.padding(top = 2.dp), color = statusColor, fontSize = 11.sp)
            }
        }
        if (track != null && track.durationMs > 0L) {
            ProgressRail(
                track = track,
                progress = progress,
                marker = pregenTriggerRatio.takeIf { it > 0f && track.isPlaying },
            )
            if (pregenTriggerRatio > 0f && track.isPlaying) {
                Text(
                    "PRE-GEN ${(pregenTriggerRatio * 100).toInt()}%",
                    color = GlacialCyan,
                    fontSize = 11.sp,
                )
            }
        } else {
            TextButton(onClick = onOpenSpotify) { Text(stringResource(R.string.open_spotify)) }
        }
    }
}
