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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.TextMuted

/** Editable Model Cascades, Geo Coordinates, and Format Clock cadence controls. */
@Composable
fun FormatClockTuningCard(
    settings: StationSettings,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
    onModelsChanged: () -> Unit,
) {
    var latText by androidx.compose.runtime.saveable
        .rememberSaveable(settings.lat) { mutableStateOf(settings.lat.toString()) }
    var lonText by androidx.compose.runtime.saveable
        .rememberSaveable(settings.lon) { mutableStateOf(settings.lon.toString()) }
    var llmText by androidx.compose.runtime.saveable.rememberSaveable(settings.llmModels) {
        mutableStateOf(settings.llmModels.joinToString("\n"))
    }
    var ttsText by androidx.compose.runtime.saveable.rememberSaveable(settings.ttsModels) {
        mutableStateOf(settings.ttsModels.joinToString("\n"))
    }
    val fc = settings.formatClock

    CaveCard {
        Text("LOCATION & MODEL CASCADES", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = latText,
                onValueChange = { v ->
                    latText = v
                    v.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }?.let { d -> onUpdateSettings { it.copy(lat = d) } }
                },
                label = { Text("Latitude") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            OutlinedTextField(
                value = lonText,
                onValueChange = { v ->
                    lonText = v
                    v.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }?.let { d -> onUpdateSettings { it.copy(lon = d) } }
                },
                label = { Text("Longitude") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
        }
        OutlinedTextField(
            llmText,
            { llmText = it },
            label = { Text("LLM Model Cascade (one per line)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            ttsText,
            { ttsText = it },
            label = { Text("TTS Model Cascade (one per line)") },
            modifier = Modifier.fillMaxWidth(),
        )

        fun models(text: String) =
            text
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
        val llms = models(llmText)
        val tts = models(ttsText)
        val valid = (llms.isNotEmpty() && tts.isNotEmpty() && (llms + tts).all { it.matches(Regex("[a-zA-Z0-9._:/-]{1,160}")) })
        androidx.compose.material3.Button(enabled = valid && (llms != settings.llmModels || tts != settings.ttsModels), onClick = {
            onUpdateSettings { it.copy(llmModels = llms, ttsModels = tts) }
            onModelsChanged()
        }) { Text("Apply model changes") }
        if (!valid)Text("Use one valid model name per line", color = com.cavefm.ui.theme.BroadcastCrimson)
    }

    CaveCard {
        androidx.compose.material3.FilterChip(
            selected = settings.freestyle,
            onClick = { onUpdateSettings { it.copy(freestyle = !it.freestyle) } },
            label = {
                Text(
                    if (settings.freestyle) {
                        stationCopy("Freestyle · Νέα σκετς και ατάκες", "Freestyle · New sketches and lines")
                    } else {
                        stationCopy("Πρώτα τα έτοιμα clips", "Saved clips first")
                    },
                )
            },
        )
        Text(
            stationCopy(
                "Με το Freestyle ο DJ γράφει νέο κείμενο και χρησιμοποιεί το όριο σύνθεσης φωνής. Τα έτοιμα clips μένουν διαθέσιμα.",
                "Freestyle writes fresh material and uses the voice budget. Saved clips stay available.",
            ),
            style = MaterialTheme.typography.bodySmall,
        )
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
        Text("Bed duck · newly rendered skits: ${settings.audio.bedDuckDb.toInt()} dB", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Slider(
            value = settings.audio.bedDuckDb,
            onValueChange = { v -> onUpdateSettings { it.copy(audio = it.audio.copy(bedDuckDb = v)) } },
            valueRange = -26f..-10f,
        )
    }
}
