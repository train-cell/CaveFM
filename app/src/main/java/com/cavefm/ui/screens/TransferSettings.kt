package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.navigation.ConsoleActions
import com.cavefm.ui.theme.ArmedAmber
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
    val ctx = LocalContext.current
    var preview by remember { mutableStateOf<StationSettings?>(null) }
    var importText by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text(stationCopy("Σχετικά με το CaveFM 108.8", "About CaveFM 108.8")) },
            text = {
                Text(
                    "CaveFM is an independent open-source project licensed under MIT. " +
                        "It is not affiliated with, endorsed by, or sponsored by Amazon, Spotify, Google, or Rockstar Games. " +
                        "All trademarks belong to their respective owners.\n\n" +
                        "Strictly for personal, local, in-home playback on your own speaker.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text(stationCopy("Κλείσιμο", "Close")) } },
        )
    }

    CaveCard {
        Text(
            stationCopy("ΕΞΑΓΩΓΗ / ΔΙΑΓΝΩΣΤΙΚΑ / ΠΛΗΡΟΦΟΡΙΕΣ", "EXPORT / DIAGNOSTICS / ABOUT"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        val exported = remember { mutableStateOf<Pair<String, String>?>(null) }
        Text(
            stationCopy(
                "Κανένα αρχείο δεν περιέχει κλειδιά, tokens, διευθύνσεις με διαπιστευτήρια ή άδειες SAF. Οι συναινέσεις ιδιωτικότητας και η ενεργή πηγή μένουν πάντα τοπικές στη συσκευή.",
                "Neither export includes keys, tokens, credentialed URLs, or SAF permissions. Privacy consents and active source always remain device-local.",
            ),
            fontSize = 11.sp,
            color = TextMuted,
        )
        val presetTitle = stationCopy("Κοινόχρηστο preset", "Shared preset")
        val backupTitle = stationCopy("Ιδιωτικό backup", "Private backup")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 360.dp
            val actions: @Composable () -> Unit = {
                Button(
                    onClick = { exported.value = presetTitle to repo.exportPresetJson() },
                    modifier = if (narrow) Modifier.fillMaxWidth().heightIn(min = 48.dp) else Modifier.heightIn(min = 48.dp),
                ) { Text(stationCopy("Κοινόχρηστο preset", "Shared preset")) }
                TextButton(
                    onClick = { exported.value = backupTitle to onExport() },
                    modifier = if (narrow) Modifier.fillMaxWidth().heightIn(min = 48.dp) else Modifier.heightIn(min = 48.dp),
                ) { Text(stationCopy("Ιδιωτικό backup", "Export private backup (full JSON)")) }
            }
            if (narrow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions()
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
            }
        }
        exported.value?.let { (label, body) ->
            AlertDialog(
                onDismissRequest = { exported.value = null },
                title = { Text(label) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(body, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { ConsoleActions.shareDiagnostics(ctx, body) }) {
                        Text(stationCopy("Κοινοποίηση αρχείου", "Export / Share"))
                    }
                },
                confirmButton = { TextButton(onClick = { exported.value = null }) { Text(stationCopy("Κλείσιμο", "Close")) } },
            )
        }
        OutlinedTextField(
            value = importText,
            onValueChange = { importText = it },
            label = { Text(stationCopy("Επικόλληση JSON σταθμού", "Paste station JSON")) },
            modifier = Modifier.fillMaxWidth(),
        )
        val invalidLabel = stationCopy("Μη έγκυρο JSON", "Invalid JSON")
        val importedLabel = stationCopy("Εισήχθη!", "Imported!")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    importFeedback = if (repo.preview(importText).also { preview = it } == null) invalidLabel else null
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stationCopy("Εισαγωγή", "Import")) }
            Button(onClick = onShareDiagnostics, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stationCopy("Διαγνωστικά", "Share Diagnostics"))
            }
        }
        preview?.let { candidate ->
            val changes = repo.diff(candidate)
            val skippedLocal = repo.skippedLocalFields(importText)
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text(stationCopy("Έλεγχος αλλαγών σταθμού", "Review station changes")) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (changes.isEmpty()) Text(stationCopy("Καμία αλλαγή", "No changes"))
                        changes.forEach { (field, pair) ->
                            Text(field, color = GlacialCyan)
                            Text(pair.first + " → " + pair.second)
                        }
                        if (skippedLocal.isNotEmpty()) {
                            Text(
                                stationCopy(
                                    "Μένουν τοπικά (δεν αλλάζουν από αρχείο): ${skippedLocal.joinToString()}",
                                    "Stayed device-local (protected): ${skippedLocal.joinToString()}",
                                ),
                                color = ArmedAmber,
                                fontSize = 11.sp,
                            )
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { preview = null }) { Text(stationCopy("Ακύρωση", "Cancel")) } },
                confirmButton = {
                    Button(enabled = changes.isNotEmpty(), onClick = {
                        if (onImport(importText)) {
                            onModelsChanged()
                            importFeedback = importedLabel
                        }
                        preview = null
                    }) { Text(stationCopy("Εφαρμογή", "Apply")) }
                },
            )
        }
        importFeedback?.let { Text(it, fontSize = 12.sp, color = MonitoringEmerald) }
        TextButton(onClick = { showAbout = true }) {
            Text(stationCopy("Σχετικά & Όροι Ανοιχτού Κώδικα", "About & Open-Source Disclaimers"))
        }
    }
}
