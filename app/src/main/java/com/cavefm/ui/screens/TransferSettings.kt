package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

@Composable internal fun TransferSettings(
    repo: com.cavefm.data.repo.SettingsRepository,
    onModelsChanged: () -> Unit,
    onExport: () -> String,
    onImport: (String) -> Boolean,
    onShareDiagnostics: () -> Unit,
) {
    var preview by remember { mutableStateOf<com.cavefm.domain.model.StationSettings?>(null) }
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

    CaveCard {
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
            Button(onClick = {
                importFeedback =
                    if (repo.preview(importText).also { preview = it } ==
                        null
                    ) {
                        "Invalid JSON"
                    } else {
                        null
                    }
            }) { Text("Import") }
            Button(onClick = onShareDiagnostics) { Text("Share Diagnostics") }
        }
        preview?.let { candidate ->
            val changes = repo.diff(candidate)
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text("Review station changes") },
                text = {
                    androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        if (changes.isEmpty())Text("No changes")
                        changes.forEach { (field, pair) ->
                            Text(field, color = GlacialCyan)
                            Text(pair.first + " → " + pair.second)
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { preview = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(enabled = changes.isNotEmpty(), onClick = {
                        if (onImport(importText)) {
                            onModelsChanged()
                            importFeedback = "Imported!"
                        }
                        preview = null
                    }) { Text("Apply") }
                },
            )
        }
        importFeedback?.let { Text(it, fontSize = 12.sp, color = MonitoringEmerald) }
        TextButton(onClick = { showAbout = true }) { Text("About & Open-Source Disclaimers") }
    }
}
