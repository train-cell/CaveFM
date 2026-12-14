package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.AudioDuckMode
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import java.util.Locale

/** Station tuning, audio engine controls, JSON import/export, and About dialog. */
@Composable
fun SettingsTuningSection(
    settings: StationSettings,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
    onModelsChanged: () -> Unit,
    onExport: () -> String,
    onImport: (String) -> Boolean,
    onShareDiagnostics: () -> Unit,
) {
    var importText by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("About CaveFM 108.8") },
            text = {
                Text(
                    "CaveFM is an independent open-source project licensed under MIT. " +
                        "It is not affiliated with, endorsed by, or sponsored by Amazon, Spotify, Google, or Rockstar Games. " +
                        "All trademarks belong to their respective owners.\n\n" +
                        "Strictly for personal, local, in-home playback on your own speaker.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("Close") } },
        )
    }

    StudioCard {
        Text("STATION & AUDIO TUNING", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Text("Language: ${settings.language.name}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LanguageMode.entries.forEach { lang ->
                TextButton(onClick = { onUpdateSettings { it.copy(language = lang) } }) {
                    Text(lang.name, color = if (settings.language == lang) GlacialCyan else TextMuted)
                }
            }
        }
        Text("Edginess ${settings.edginess}/10", fontSize = 13.sp)
        Slider(
            value = settings.edginess.toFloat(),
            onValueChange = { v -> onUpdateSettings { it.copy(edginess = v.toInt()) } },
            valueRange = 1f..10f,
            steps = 8,
        )
        OutlinedTextField(
            value = settings.customSystemPrompt,
            onValueChange = { v -> onUpdateSettings { it.copy(customSystemPrompt = v) } },
            label = { Text("Live AI System Prompt (all DJs)") },
            placeholder = { Text("Extra personality rules, caustic topics, inside jokes for live breaks…") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.city,
            onValueChange = { v -> onUpdateSettings { it.copy(city = v) } },
            label = { Text("City") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = settings.rssFeeds.joinToString("\n"),
            onValueChange = { v -> onUpdateSettings { it.copy(rssFeeds = v.lines().filter { l -> l.isNotBlank() }) } },
            label = { Text("RSS feeds (one per line)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Duck mode: ${settings.audio.duckMode.name}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AudioDuckMode.entries.forEach { mode ->
                val short =
                    when (mode) {
                        AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK -> "FocusDuck"
                        AudioDuckMode.CONCURRENT_DIRECT -> "Concurrent"
                        AudioDuckMode.PAUSE_RESUME_WITH_BED -> "PauseBed"
                    }
                TextButton(onClick = { onUpdateSettings { it.copy(audio = it.audio.copy(duckMode = mode)) } }) {
                    Text(short, color = if (settings.audio.duckMode == mode) GlacialCyan else TextMuted)
                }
            }
        }
        Text("Default FX: ${settings.audio.defaultFxPreset.name}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(FxPreset.FM_BROADCAST, FxPreset.PIRATE_GRITTY, FxPreset.LATE_NIGHT_INTIMATE, FxPreset.CLEAN_STUDIO).forEach { fx ->
                TextButton(onClick = { onUpdateSettings { it.copy(audio = it.audio.copy(defaultFxPreset = fx)) } }) {
                    Text(fx.name.take(6), fontSize = 11.sp, color = if (settings.audio.defaultFxPreset == fx) GlacialCyan else TextMuted)
                }
            }
        }
        Text("Voice gain: ${String.format(Locale.US, "%+.1f", settings.audio.voiceGainDb)} dB", fontSize = 12.sp)
        Slider(
            value = settings.audio.voiceGainDb,
            onValueChange = { v -> onUpdateSettings { it.copy(audio = it.audio.copy(voiceGainDb = v)) } },
            valueRange = -6f..6f,
        )
        Text("Pre-gen ratio: ${(settings.formatClock.pregenTriggerRatio * 100).toInt()}%", fontSize = 12.sp)
        Slider(
            value = settings.formatClock.pregenTriggerRatio,
            onValueChange = { v -> onUpdateSettings { it.copy(formatClock = it.formatClock.copy(pregenTriggerRatio = v)) } },
            valueRange = 0.50f..0.85f,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { onUpdateSettings { it.copy(audio = it.audio.copy(prependStaticSfx = !it.audio.prependStaticSfx)) } }) {
                Text("Static SFX: ${if (settings.audio.prependStaticSfx) "ON" else "OFF"}")
            }
            TextButton(onClick = { onUpdateSettings { it.copy(oledBurnInProtection = !it.oledBurnInProtection) } }) {
                Text("Burn-in: ${if (settings.oledBurnInProtection) "ON" else "OFF"}")
            }
            TextButton(onClick = { onUpdateSettings { it.copy(autoStartOnBoot = !it.autoStartOnBoot) } }) {
                Text("Boot: ${if (settings.autoStartOnBoot) "ON" else "OFF"}")
            }
        }
    }

    FormatClockTuningCard(
        settings = settings,
        onUpdateSettings = onUpdateSettings,
        onModelsChanged = onModelsChanged,
    )

    StudioCard {
        Text("EXPORT / DIAGNOSTICS / ABOUT", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        val exported = remember { mutableStateOf<String?>(null) }
        Button(onClick = { exported.value = onExport() }) { Text("Export Station JSON (zero secrets)") }
        exported.value?.let { Text(it, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 6) }
        OutlinedTextField(
            value = importText,
            onValueChange = { importText = it },
            label = { Text("Paste station JSON") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { importFeedback = if (onImport(importText)) "Imported!" else "Invalid JSON" }) { Text("Import") }
            Button(onClick = onShareDiagnostics) { Text("Share Diagnostics") }
        }
        importFeedback?.let { Text(it, fontSize = 12.sp, color = MonitoringEmerald) }
        TextButton(onClick = { showAbout = true }) { Text("About & Open-Source Disclaimers") }
    }
}
