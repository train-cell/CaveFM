package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.TextMuted

/** Editable Model Cascades, Geo Coordinates, and Format Clock cadence controls. */
@Composable
fun FormatClockTuningCard(
    settings: StationSettings,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
    onModelsChanged: () -> Unit,
) {
    var latText by remember(settings.lat) { mutableStateOf(settings.lat.toString()) }
    var lonText by remember(settings.lon) { mutableStateOf(settings.lon.toString()) }
    var llmText by remember(settings.llmModels) { mutableStateOf(settings.llmModels.joinToString("\n")) }
    var ttsText by remember(settings.ttsModels) { mutableStateOf(settings.ttsModels.joinToString("\n")) }
    val fc = settings.formatClock

    StudioCard {
        Text("LOCATION & MODEL CASCADES", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = latText,
                onValueChange = { v ->
                    latText = v
                    v.toDoubleOrNull()?.let { d -> onUpdateSettings { it.copy(lat = d) } }
                },
                label = { Text("Latitude") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            OutlinedTextField(
                value = lonText,
                onValueChange = { v ->
                    lonText = v
                    v.toDoubleOrNull()?.let { d -> onUpdateSettings { it.copy(lon = d) } }
                },
                label = { Text("Longitude") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
        }
        OutlinedTextField(
            value = llmText,
            onValueChange = { v ->
                llmText = v
                val list = v.lines().map { it.trim() }.filter { it.isNotBlank() }
                if (list.isNotEmpty()) {
                    onUpdateSettings { it.copy(llmModels = list) }
                    onModelsChanged()
                }
            },
            label = { Text("LLM Model Cascade (one per line)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = ttsText,
            onValueChange = { v ->
                ttsText = v
                val list = v.lines().map { it.trim() }.filter { it.isNotBlank() }
                if (list.isNotEmpty()) {
                    onUpdateSettings { it.copy(ttsModels = list) }
                    onModelsChanged()
                }
            },
            label = { Text("TTS Model Cascade (one per line)") },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    StudioCard {
        Text("FORMAT CLOCK & BED DUCKING", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Text(
            "Stinger every ${fc.stingerEveryNTracks} tracks • Break every ${fc.djBreakMinTracks}–${fc.djBreakMaxTracks} tracks",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Slider(
            value = fc.stingerEveryNTracks.toFloat(),
            onValueChange = { v -> onUpdateSettings { it.copy(formatClock = it.formatClock.copy(stingerEveryNTracks = v.toInt())) } },
            valueRange = 1f..6f,
            steps = 4,
        )
        Text(
            "Skit every ${fc.skitEveryNTracks} tracks • Caller every ${fc.multiSpeakerEveryNBreaks} breaks",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Slider(
            value = fc.skitEveryNTracks.toFloat(),
            onValueChange = { v -> onUpdateSettings { it.copy(formatClock = it.formatClock.copy(skitEveryNTracks = v.toInt())) } },
            valueRange = 4f..16f,
            steps = 11,
        )
        Text(
            "News interval: ${fc.newsBulletinIntervalMin} min • Max words: ${fc.maxScriptWords}",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Slider(
            value = fc.newsBulletinIntervalMin.toFloat(),
            onValueChange = { v -> onUpdateSettings { it.copy(formatClock = it.formatClock.copy(newsBulletinIntervalMin = v.toInt())) } },
            valueRange = 30f..240f,
            steps = 6,
        )
        Text("Bed duck: ${settings.audio.bedDuckDb.toInt()} dB", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Slider(
            value = settings.audio.bedDuckDb,
            onValueChange = { v -> onUpdateSettings { it.copy(audio = it.audio.copy(bedDuckDb = v)) } },
            valueRange = -26f..-10f,
        )
    }
}
