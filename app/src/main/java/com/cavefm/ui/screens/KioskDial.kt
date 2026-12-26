package com.cavefm.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.reduceMotion
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.CaveFmMono
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import kotlin.math.cos
import kotlin.math.sin

/** NEW-03: 4th Living Room distance skin readable from across the room (3 m). */
@Composable internal fun LivingRoomKioskPage(
    state: StationUiState,
    settings: StationSettings,
    time: String,
    confirm: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StageHeader(settings, state, time)
        if (state.speaking != null) {
            Text(
                "● " + localizedPhase(DirectorPhase.ON_AIR) + " · " + state.speaking.personaName,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = BroadcastCrimson,
            )
        }
        Text(
            state.currentTrack?.name ?: stringResource(R.string.wait_track),
            fontSize = 44.sp,
            lineHeight = 48.sp,
            fontWeight = FontWeight.Black,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        state.currentTrack?.artist?.let {
            Text(it, fontSize = 26.sp, color = GlacialCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.outputLost) {
            Button(onClick = confirm) { Text(stringResource(R.string.confirm_route)) }
        }
        state.activePersona?.let {
            Text("${it.name} · ${it.subtitle}", fontSize = 20.sp, color = TextMuted)
        }
        Text(
            if (state.outputLost) {
                stringResource(R.string.no_output)
            } else {
                stringResource(R.string.phone_audio)
            },
            fontSize = 16.sp,
            color = TextMuted,
        )
    }
}

@Composable internal fun localizedPhase(phase: DirectorPhase): String =
    stationCopy(
        when (phase) {
            DirectorPhase.ON_AIR -> "ΣΤΟΝ ΑΕΡΑ"
            DirectorPhase.ARMED -> "ΕΤΟΙΜΟ"
            DirectorPhase.PRE_GENERATING -> "ΠΡΟΕΤΟΙΜΑΣΙΑ"
            DirectorPhase.MONITORING -> "ΠΑΡΑΤΗΡΗΣΗ"
            DirectorPhase.STOPPED -> "ΣΤΑΜΑΤΗΜΕΝΟ"
        },
        when (phase) {
            DirectorPhase.ON_AIR -> "ON AIR"
            DirectorPhase.ARMED -> "ARMED"
            DirectorPhase.PRE_GENERATING -> "PRE-GEN"
            DirectorPhase.MONITORING -> "MONITORING"
            DirectorPhase.STOPPED -> "STOPPED"
        },
    )

@Composable internal fun AnalogDial(
    level: Float,
    state: StationUiState,
    settings: StationSettings,
    modifier: Modifier,
) {
    val still = reduceMotion()
    val target =
        if (still) {
            0f
        } else if (state.speaking?.segmentType == SegmentType.STINGER) {
            1f
        } else {
            (level * 3).coerceIn(0f, 1f)
        }
    val needle by animateFloatAsState(target, label = "VU")
    Box(modifier.background(Color(0xFF161716), RoundedCornerShape(12.dp)), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val origin = Offset(size.width / 2, size.height * .8f)
            val r = minOf(size.width * .46f, size.height * .7f)

            fun point(
                i: Float,
                d: Float,
            ): Offset {
                val rad = Math.PI * (1.15 + i * .70)
                return origin + Offset(cos(rad).toFloat() * r * d, sin(rad).toFloat() * r * d)
            }
            repeat(
                61,
            ) { i ->
                drawLine(
                    if (i > 48) BroadcastCrimson else ArmedAmber,
                    point(i / 60f, 1f),
                    point(i / 60f, if (i % 5 == 0).81f else .93f),
                    1.2.dp.toPx(),
                )
            }
            drawLine(BroadcastCrimson, origin, point(needle, .92f), 3.dp.toPx())
            drawCircle(ArmedAmber, 5.dp.toPx(), origin)
        }
        Text(
            settings.frequency.substringBefore(' ') + " MHz",
            color = ArmedAmber,
            fontFamily = CaveFmMono,
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}
