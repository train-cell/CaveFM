package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.music.PlaybackCommand
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState

@Composable internal fun MusicControls(
    state: StationUiState,
    source: String,
    onSkip: (() -> Unit)? = null,
    send: (PlaybackCommand) -> Unit,
) {
    if (state.phase == DirectorPhase.ON_AIR && onSkip != null) {
        androidx.compose.material3.OutlinedButton(onClick = onSkip, enabled = !state.outputLost) {
            Text(
                androidx.compose.ui.res
                    .stringResource(com.cavefm.R.string.skip_break),
            )
        }
        return
    }
    if (source != "SPOTIFY" && source != "LOCAL_FOLDER") return
    val current = state.currentTrack
    // FIX-06: hide dead disabled transport controls when no source is active yet.
    if (current == null && state.phase == DirectorPhase.STOPPED) return
    val enabled = !state.playbackPending && !state.outputLost && state.phase != DirectorPhase.STOPPED && state.phase != DirectorPhase.ON_AIR
    val local = source == "LOCAL_FOLDER"
    val play = current?.isPlaying != true
    val shuffle = current?.shuffle
    val repeat = current?.repeatMode
    val on = stationCopy("Ενεργό", "On")
    val off = stationCopy("Ανενεργό", "Off")
    val unavailable = stationCopy("Μη διαθέσιμο", "Unavailable")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        ModeButton(
            Icons.Rounded.Shuffle,
            stationCopy("Τυχαία σειρά", "Shuffle"),
            when (shuffle) {
                true -> on
                false -> off
                null -> unavailable
            },
            shuffle == true,
            enabled && shuffle != null,
        ) {
            send(if (shuffle == true)PlaybackCommand.SHUFFLE_OFF else PlaybackCommand.SHUFFLE_ON)
        }
        IconButton(onClick = { send(PlaybackCommand.PREVIOUS) }, enabled = enabled && current != null) {
            Icon(Icons.Rounded.SkipPrevious, stationCopy("Προηγούμενο κομμάτι", "Previous track"), Modifier.size(32.dp))
        }
        FilledIconButton(
            onClick = { send(if (play)PlaybackCommand.PLAY else PlaybackCommand.PAUSE) },
            enabled = enabled && (!local || current != null),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = GlacialCyan, contentColor = AbyssVoid),
            modifier = Modifier.size(56.dp),
        ) {
            Icon(
                if (play)Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                if (play)stationCopy("Αναπαραγωγή μουσικής", "Play music") else stationCopy("Παύση μουσικής", "Pause music"),
                Modifier.size(34.dp),
            )
        }
        IconButton(onClick = { send(PlaybackCommand.NEXT) }, enabled = enabled && current != null) {
            Icon(Icons.Rounded.SkipNext, stationCopy("Επόμενο κομμάτι", "Next track"), Modifier.size(32.dp))
        }
        ModeButton(
            if (repeat == "track")Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            stationCopy("Επανάληψη", "Repeat"),
            when (repeat) {
                "track" -> stationCopy("Ένα κομμάτι", "One track")
                "context" -> stationCopy("Όλα", "All tracks")
                "off" -> off
                else -> unavailable
            },
            repeat == "track" || repeat == "context",
            enabled && repeat != null,
        ) {
            send(
                when {
                    repeat == "context" -> PlaybackCommand.REPEAT_ONE
                    repeat == "track" && !local -> PlaybackCommand.REPEAT_OFF
                    else -> PlaybackCommand.REPEAT_ALL
                },
            )
        }
    }
    if (state.playbackFailed) {
        Text(
            if (local) {
                stationCopy("Έλεγξε τον φάκελο μουσικής.", "Check your music folder.")
            } else {
                stationCopy(
                    "Η εντολή απέτυχε. Έλεγξε τη σύνδεση και την ενεργή συσκευή στο Spotify.",
                    "Command failed. Check your Spotify connection and active device.",
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = ArmedAmber,
        )
    }
}

@Composable private fun ModeButton(
    icon: ImageVector,
    label: String,
    mode: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { stateDescription = mode },
        colors =
            IconButtonDefaults.iconButtonColors(
                contentColor = if (active)GlacialCyan else TextMuted,
                containerColor = GlacialCyan.copy(alpha = if (active && enabled).12f else 0f),
            ),
    ) {
        Icon(icon, label)
    }
}
