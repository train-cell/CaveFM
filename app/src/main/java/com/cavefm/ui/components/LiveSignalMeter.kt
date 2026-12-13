package com.cavefm.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import kotlinx.coroutines.delay
import kotlin.math.sqrt

@Composable fun MeterBars(
    level: Float,
    modifier: Modifier = Modifier,
    isOnAir: Boolean = false,
    isMusicPlaying: Boolean = false,
    label: String = stringResource(R.string.signal),
) {
    val motion = !reduceMotion()
    val live = isOnAir || level > 0.015f
    val rms = if (live)level.coerceIn(0f, 1f) else 0f
    val text =
        when {
            live -> label + " " + (100 * rms).toInt() + "%"
            isMusicPlaying -> stringResource(R.string.music_playing)
            else -> stringResource(R.string.no_voice)
        }
    val history = remember { FloatArray(32) }
    val caps = remember { FloatArray(32) }
    val velocity = remember { FloatArray(32) }
    var tick by remember { mutableIntStateOf(0) }
    val input by androidx.compose.runtime.rememberUpdatedState(rms)
    LaunchedEffect(live, motion) {
        history.fill(0f)
        caps.fill(0f)
        velocity.fill(0f)
        tick++
        if (!live || !motion)return@LaunchedEffect
        while (true) {
            history.copyInto(history, 0, 1)
            history[31] = sqrt(input)
            for (i in caps.indices) {
                if (history[i] >= caps[i]) {
                    caps[i] = history[i]
                    velocity[i] = -.03f
                } else {
                    velocity[i] += .006f
                    caps[i] = maxOf(history[i], caps[i] - velocity[i].coerceAtLeast(0f))
                }
            }
            tick++
            delay(50)
        }
    }
    Canvas(modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = text }) {
        if (tick < 0)return@Canvas
        val w = size.width / 32
        val c = if (live)BroadcastCrimson else GlacialCyan
        for (i in 0..31) {
            val v =
                if (motion) {
                    history[i]
                } else if (i < rms * 32) {
                    .4f
                } else {
                    0f
                }
            val h = maxOf(3.dp.toPx(), size.height * .92f * v)
            val x = w * (i + .15f)
            drawRoundRect(c, Offset(x, (size.height - h) / 2), Size(.7f * w, h), CornerRadius(3f))
            if (motion &&
                caps[i] > 0
            ) {
                drawLine(
                    MonitoringEmerald,
                    Offset(x, size.height * (.48f - .46f * caps[i])),
                    Offset(x + .7f * w, size.height * (.48f - .46f * caps[i])),
                    2.dp.toPx(),
                )
            }
        }
    }
}
