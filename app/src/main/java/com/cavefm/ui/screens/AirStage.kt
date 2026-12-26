package com.cavefm.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.R
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.ui.AirMode
import com.cavefm.ui.components.AlbumWindow
import com.cavefm.ui.components.MeterBars
import com.cavefm.ui.formatClock
import com.cavefm.ui.mode
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState

internal val AirMode.tint get() =
    when (this) {
        AirMode.MIC -> BroadcastCrimson
        AirMode.LOCAL -> ArmedAmber
        AirMode.SUSPENDED, AirMode.MUTED -> Color(0xFFFFBA7D)
        else -> GlacialCyan
    }

@Composable internal fun StageHeader(
    settings: StationSettings,
    state: StationUiState,
    time: String,
) {
    val mode = state.mode()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(settings.stationName.uppercase() + " ")
                pushStyle(
                    androidx.compose.ui.text
                        .SpanStyle(color = GlacialCyan),
                )
                append(settings.frequency.substringBefore(' '))
                pop()
            },
            Modifier.weight(1f),
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-.6).sp,
        )
        Text(time, style = MaterialTheme.typography.labelMedium, color = Color(0xFFC8DEED))
    }
    Canvas(Modifier.fillMaxWidth().height(19.dp)) {
        val step = 9.dp.toPx()
        repeat(
            (size.width / step).toInt() + 1,
        ) { i -> drawLine(Color(0xFF4D687E), Offset(i * step, 4.dp.toPx()), Offset(i * step, size.height - 4.dp.toPx()), 1.dp.toPx()) }
        drawLine(MonitoringEmerald, Offset(size.width * .71f, 0f), Offset(size.width * .71f, size.height), 3.dp.toPx())
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val label =
            when (mode) {
                AirMode.MIC -> R.string.mic
                AirMode.LOCAL -> R.string.local_clip
                AirMode.STANDBY -> R.string.standby
                AirMode.MUSIC -> R.string.music
                AirMode.SUSPENDED -> R.string.suspended
                AirMode.MUTED -> R.string.music_only
                AirMode.WAITING -> R.string.waiting
            }
        Text("●  " + stringResource(label), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = mode.tint)
        state.activePersona?.let {
            Text(
                it.name.uppercase() + " / " + "%02d–%02d".format(it.startHour, it.endHour),
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted,
            )
        }
    }
}

@Composable internal fun StageVisual(
    state: StationUiState,
    level: Float,
    modifier: Modifier = Modifier,
    offlineStrict: Boolean = false,
    onTint: (Color) -> Unit = {},
) {
    val mode = state.mode()
    if (mode == AirMode.SUSPENDED || state.speaking != null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            MeterBars(if (state.outputLost) 0f else level, isOnAir = !state.outputLost)
        }
    } else {
        AlbumWindow(state.currentTrack?.albumArtUrl, modifier, onTint, offlineStrict = offlineStrict)
    }
}

@Composable internal fun StageTitle(
    state: StationUiState,
    settings: StationSettings,
    kiosk: Boolean = false,
) {
    val mode = state.mode()
    val track = state.currentTrack
    val clip = state.speaking
    val title =
        when (mode) {
            AirMode.MIC -> clip?.personaName ?: settings.stationName
            AirMode.LOCAL -> settings.stationName + " " + settings.frequency.substringBefore(' ')
            AirMode.SUSPENDED -> stringResource(R.string.lost)
            AirMode.STANDBY -> stringResource(R.string.listen_now)
            else -> track?.name ?: stringResource(R.string.wait_track)
        }
    val sub =
        when (mode) {
            AirMode.SUSPENDED -> stringResource(R.string.voice_paused)
            AirMode.LOCAL -> stringResource(R.string.local_station_id) + " · " + (clip?.durationSec?.toInt() ?: 0) + "″"
            AirMode.MIC -> state.activePersona?.subtitle?.ifBlank { null } ?: stringResource(R.string.voice_role)
            else -> track?.artist ?: settings.frequency
        }
    Column {
        Text(
            title,
            fontSize = if (kiosk)38.sp else 30.sp,
            lineHeight = if (kiosk)43.sp else 34.sp,
            letterSpacing = (-1).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(sub, color = TextMuted, fontSize = if (kiosk)21.sp else 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun ProgressRail(
    track: TrackInfo,
    progress: Long,
    marker: Float? = null,
) {
    if (track.durationMs <= 0)return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(Color(0xFF233649)),
        ) {
            Spacer(Modifier.fillMaxWidth((progress.toFloat() / track.durationMs).coerceIn(0f, 1f)).fillMaxHeight().background(GlacialCyan))
        }
        marker?.let { at ->
            Box(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth(at).height(5.dp), contentAlignment = Alignment.CenterEnd) {
                    Spacer(Modifier.size(4.dp).background(MonitoringEmerald))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatClock(progress), style = MaterialTheme.typography.labelMedium)
            Text("−" + formatClock((track.durationMs - progress).coerceAtLeast(0L)), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable internal fun CueStrip(
    title: String,
    detail: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .drawBehind {
                drawLine(tint, Offset.Zero, Offset(0f, size.height), 6.dp.toPx())
            }.padding(start = 15.dp, top = 3.dp, bottom = 3.dp),
    ) {
        Text(title, fontWeight = FontWeight.Bold)
        Text(detail, color = TextMuted, fontSize = 14.sp)
    }
}
