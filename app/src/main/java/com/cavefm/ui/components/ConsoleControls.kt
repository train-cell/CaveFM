package com.cavefm.ui.components

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.TextMuted

@Composable fun reduceMotion(): Boolean {
    val context = LocalContext.current
    return Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}

@Composable fun CaveChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(selected, onClick, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
}

@Composable fun TactilePad(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = GlacialCyan,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Button(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
        modifier = modifier.heightIn(min = 68.dp),
        shape = RoundedCornerShape(9.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = .12f), contentColor = accent),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (enabled)accent.copy(alpha = .6f) else StoneBorderDark),
        enabled = enabled,
        contentPadding = PaddingValues(10.dp),
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(8.dp)) {
        Text(value, style = MaterialTheme.typography.displaySmall, color = MonitoringEmerald)
        Text(label, color = TextMuted)
    }
}

/** Times are epoch milliseconds. Leave gaps where the probe did not run. */
@Composable fun SparklineCanvas(
    points: List<Pair<Long, Float>>,
    threshold: Float,
    description: String,
    accent: Color = GlacialCyan,
) {
    Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
        if (points.isEmpty())return@Canvas
        val lo = minOf(threshold, points.minOf { it.second }) - 1f
        val hi = maxOf(threshold, points.maxOf { it.second }) + 1f

        fun y(value: Float) = size.height * (hi - value) / (hi - lo)
        val start = points.first().first
        val width = (points.last().first - start).coerceAtLeast(1)
        drawLine(BroadcastCrimson, Offset(0f, y(threshold)), Offset(size.width, y(threshold)), 1.dp.toPx())
        var last: Offset? = null
        points.forEachIndexed { i, (time, v) ->
            val p = Offset(size.width * (time - start) / width, y(v))
            last?.takeIf { time - points[i - 1].first < 1800000L }?.let { drawLine(accent, it, p, 2.dp.toPx()) }
            drawCircle(accent, 1.4.dp.toPx(), p)
            last = p
        }
    }
}
