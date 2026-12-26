package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.DjPersona
import com.cavefm.radio.ColumnConfig
import com.cavefm.radio.ColumnScheduler
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.StationMoodPreset
import com.cavefm.radio.WeeklyShow
import com.cavefm.radio.WeeklyShowScheduler
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted

/** NEW-11: Named weekly shows editor with mood, source filter, timezone preview, conflict check & duplicate. */
@Composable
internal fun WeeklyShowsCard(
    shows: List<WeeklyShow>,
    personas: List<DjPersona>,
    timezone: String,
    onUpdateShows: (List<WeeklyShow>) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("Νυχτερινή βάρδια") }
    var startHr by remember { mutableStateOf("22") }
    var startMin by remember { mutableStateOf("00") }
    var endHr by remember { mutableStateOf("01") }
    var endMin by remember { mutableStateOf("00") }
    var selectedDays by remember { mutableStateOf(setOf(5)) }
    var djName by remember { mutableStateOf(personas.firstOrNull()?.name ?: "Echo") }
    var mood by remember { mutableStateOf("") }
    var allowedSources by remember { mutableStateOf(setOf<String>()) }
    val conflicts = remember(shows) { WeeklyShowScheduler.conflicts(shows) }
    val dayNames =
        listOf(
            1 to stationCopy("Δε", "Mo"),
            2 to stationCopy("Τρ", "Tu"),
            3 to stationCopy("Τε", "We"),
            4 to stationCopy("Πε", "Th"),
            5 to stationCopy("Πα", "Fr"),
            6 to stationCopy("Σα", "Sa"),
            7 to stationCopy("Κυ", "Su"),
        )

    CaveCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stationCopy("Εβδομαδιαίες εκπομπές (${shows.size}) · $timezone", "Weekly shows (${shows.size}) · $timezone"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = TextMuted,
            )
            TextButton(onClick = { adding = true }) { Text(stationCopy("+ Εκπομπή", "+ Show")) }
        }
        if (conflicts.isNotEmpty()) {
            Text(
                stationCopy("Σύγκρουση ωραρίου: ", "Schedule conflict: ") + conflicts.joinToString { "${it.first} × ${it.second}" },
                color = BroadcastCrimson,
                fontSize = 12.sp,
            )
        }
        shows.forEachIndexed { idx, show ->
            val daysText = show.days.mapNotNull { d -> dayNames.firstOrNull { it.first == d }?.second }.joinToString(",")
            val extras =
                listOfNotNull(
                    show.mood.takeIf { it.isNotBlank() },
                    show.allowedSources.takeIf { it.isNotEmpty() }?.joinToString("/"),
                ).joinToString(" · ")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(show.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        "${show.djName} · %02d:%02d–%02d:%02d · $daysText".format(
                            show.startMinute / 60,
                            show.startMinute % 60,
                            show.endMinute / 60,
                            show.endMinute % 60,
                        ) + if (extras.isNotBlank()) " · $extras" else "",
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
                CaveChip(if (show.enabled) "ON" else "OFF", show.enabled) {
                    onUpdateShows(shows.mapIndexed { i, s -> if (i == idx) s.copy(enabled = !s.enabled) else s })
                }
                TextButton(onClick = { onUpdateShows(shows + show.copy(name = "${show.name} (2)")) }) { Text("⧉") }
                TextButton(onClick = { onUpdateShows(shows.filterIndexed { i, _ -> i != idx }) }) { Text("×") }
            }
        }
        if (shows.any { it.enabled }) {
            Text(
                stationCopy(
                    "Προεπισκόπηση εβδομάδας: εφαρμόζεται μόνο σε ενεργό σταθμό· χειροκίνητος DJ & Quiet υπερισχύουν.",
                    "Weekly preview: applies only while station runs; manual DJ & Quiet always take priority.",
                ),
                color = GlacialCyan,
                fontSize = 11.sp,
            )
        }
    }
    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stationCopy("Νέα εβδομαδιαία εκπομπή ($timezone)", "New weekly show ($timezone)")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(stationCopy("Τίτλος", "Title")) }, singleLine = true)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        dayNames.forEach { (d, lbl) ->
                            CaveChip(lbl, d in selectedDays) {
                                selectedDays = if (d in selectedDays) selectedDays - d else selectedDays + d
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            startHr,
                            { startHr = it.filter(Char::isDigit).take(2) },
                            Modifier.weight(1f),
                            label = { Text(stationCopy("Ώρα απ.", "Start H")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            startMin,
                            { startMin = it.filter(Char::isDigit).take(2) },
                            Modifier.weight(1f),
                            label = { Text(stationCopy("Λεπ.", "Min")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            endHr,
                            { endHr = it.filter(Char::isDigit).take(2) },
                            Modifier.weight(1f),
                            label = { Text(stationCopy("Ώρα έως", "End H")) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            endMin,
                            { endMin = it.filter(Char::isDigit).take(2) },
                            Modifier.weight(1f),
                            label = { Text(stationCopy("Λεπ.", "Min")) },
                            singleLine = true,
                        )
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        personas.filter { it.enabled }.forEach { p ->
                            CaveChip(p.name, djName == p.name) { djName = p.name }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CaveChip(stationCopy("Βασικό mood", "Base mood"), mood.isBlank()) { mood = "" }
                        StationMoodPreset.entries.forEach { preset ->
                            CaveChip(preset.title, mood == preset.name) { mood = preset.name }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CaveChip(stationCopy("Όλες οι πηγές", "All sources"), allowedSources.isEmpty()) { allowedSources = emptySet() }
                        listOf(MusicSourceType.SPOTIFY, MusicSourceType.LOCAL_FOLDER, MusicSourceType.ICY_STREAM).forEach { src ->
                            val on = src.name in allowedSources
                            CaveChip(src.name.replace('_', ' '), on) {
                                allowedSources = if (on) allowedSources - src.name else allowedSources + src.name
                            }
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stationCopy("Ακύρωση", "Cancel")) } },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && selectedDays.isNotEmpty(),
                    onClick = {
                        val sMin = (startHr.toIntOrNull() ?: 22).coerceIn(0, 23) * 60 + (startMin.toIntOrNull() ?: 0).coerceIn(0, 59)
                        val eMin = (endHr.toIntOrNull() ?: 1).coerceIn(0, 23) * 60 + (endMin.toIntOrNull() ?: 0).coerceIn(0, 59)
                        onUpdateShows(
                            shows +
                                WeeklyShow(
                                    name = name.trim(),
                                    days = selectedDays.sorted(),
                                    startMinute = sMin,
                                    endMinute = eMin,
                                    djName = djName,
                                    mood = mood,
                                    allowedSources = allowedSources.sorted(),
                                ),
                        )
                        adding = false
                    },
                ) { Text(stationCopy("Αποθήκευση", "Save")) }
            },
        )
    }
}

/** NEW-12: Recurring radio columns — toggle enabled, adjust cadence, and optionally bind to a weekly show. */
@Composable
internal fun RadioColumnsCard(
    configs: List<ColumnConfig>,
    shows: List<WeeklyShow>,
    onUpdateConfigs: (List<ColumnConfig>) -> Unit,
) {
    val showNames = remember(shows) { listOf<String?>(null) + shows.map { it.name }.distinct() }
    CaveCard {
        Text(
            stationCopy("Σταθερές στήλες ραδιοφώνου", "Recurring radio columns"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        ColumnScheduler.TEMPLATES.forEach { tmpl ->
            val cur = configs.firstOrNull { it.id == tmpl.id } ?: ColumnConfig(tmpl.id, enabled = false, everyNTracks = tmpl.everyNTracks)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tmpl.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${if (tmpl.fiction) {
                            stationCopy(
                                "Μυθοπλασία",
                                "Fiction",
                            )
                        } else {
                            stationCopy("Στήλη", "Talk")
                        }} · ${cur.everyNTracks}t · " +
                            (cur.showName ?: stationCopy("Όλες οι βάρδιες", "All shifts")),
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
                if (showNames.size > 1) {
                    CaveChip(cur.showName?.take(8) ?: stationCopy("Όλες", "All"), cur.showName != null) {
                        val idx = (showNames.indexOf(cur.showName) + 1) % showNames.size
                        onUpdateConfigs(configs.filterNot { it.id == tmpl.id } + cur.copy(showName = showNames[idx]))
                    }
                }
                CaveChip("${cur.everyNTracks}t", false) {
                    val nextN = if (cur.everyNTracks >= 12) 4 else cur.everyNTracks + 2
                    onUpdateConfigs(configs.filterNot { it.id == tmpl.id } + cur.copy(everyNTracks = nextN))
                }
                CaveChip(if (cur.enabled) "ON" else "OFF", cur.enabled) {
                    onUpdateConfigs(configs.filterNot { it.id == tmpl.id } + cur.copy(enabled = !cur.enabled))
                }
            }
        }
    }
}
