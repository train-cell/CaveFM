package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cavefm.domain.model.DjPersona
import com.cavefm.ui.shiftMap
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.TextMuted

@Composable internal fun ShiftStrip(personas: List<DjPersona>) {
    val hours = shiftMap(personas)
    val colors = listOf(GlacialCyan, MonitoringEmerald, Color(0xFFCAACFF))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = TextMuted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            hours.forEach { slot ->
                val color =
                    when (slot.size) {
                        0 -> StoneBorderDark
                        1 -> colors[personas.indexOf(slot.single()) % colors.size]
                        else -> BroadcastCrimson
                    }
                Box(Modifier.weight(1f).height(16.dp).background(color))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            personas.forEachIndexed {
                i,
                dj,
                ->
                if (dj.enabled) {
                    Text(
                        "● " + dj.name + "  " + dj.startHour + "–" + dj.endHour,
                        color = colors[i % colors.size],
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        for (overlap in listOf(false, true)) {
            val issues = hours.indices.filter { if (overlap)hours[it].size > 1 else hours[it].isEmpty() }
            if (issues.isNotEmpty()) {
                Text(
                    (if (overlap)"Overlap" else "Gap") + " · " +
                        issues.joinToString {
                            it.toString().padStart(2, '0')
                        },
                    color = if (overlap)BroadcastCrimson else ArmedAmber,
                )
            }
        }
    }
}
