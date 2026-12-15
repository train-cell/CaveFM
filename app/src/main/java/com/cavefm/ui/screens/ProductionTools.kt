package com.cavefm.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.features.PackUndoSnapshot
import com.cavefm.features.StationPack
import com.cavefm.features.StationPackManager
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun ProductionTools(
    graph: AppContainer,
    s: StationSettings,
    people: List<DjPersona>,
) {
    var selected by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Station packs", "DJ memory", "Soundboard").forEach { item ->
                CaveChip(item, selected == item) { selected = if (selected == item)"" else item }
            }
        }
        when (selected) {
            "Station packs" -> PackPanel(graph, s, people)
            "DJ memory" -> MemoryPanel(graph, s, people)
            "Soundboard" -> Soundboard(graph)
        }
    }
}

@Composable private fun PackPanel(
    graph: AppContainer,
    s: StationSettings,
    people: List<DjPersona>,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var packs by remember { mutableStateOf<List<StationPack>>(emptyList()) }
    var choice by remember { mutableStateOf<StationPack?>(null) }
    var identity by remember { mutableStateOf(true) }
    var roster by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val undo by graph.packs.undoAvailable.collectAsStateWithLifecycle()
    LaunchedEffect(ctx) {
        packs =
            withContext(Dispatchers.IO) {
                ctx.assets.list("").orEmpty().filter { it.endsWith(".json") }.mapNotNull { path ->
                    ctx.assets
                        .open(path)
                        .bufferedReader()
                        .use { StationPackManager.decode(it.readText()) }
                }
            }
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    choice =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                                    val text = StringBuilder()
                                    while (true) {
                                        val c = reader.read()
                                        if (c < 0)break
                                        check(text.length < 262144)
                                        text.append(c.toChar())
                                    }
                                    StationPackManager.decode(text.toString())
                                }
                            }.getOrNull()
                        }
                    message = if (choice == null)"Invalid pack or schedule" else ""
                }
            }
        }
    CaveCard {
        Text("Station packs", fontWeight = FontWeight.Bold)
        packs.forEach { p -> TextButton(onClick = { choice = p }) { Text(p.title) } }
        TextButton(onClick = { picker.launch(arrayOf("application/json", "text/plain")) }) { Text("Open pack JSON") }
        choice?.let { pack ->
            val reviewed = remember(pack) { PackUndoSnapshot(s, people) }
            val diff = StationPackManager.previewDiff(reviewed.settings, reviewed.personas, pack)
            Text("${pack.title} · ${pack.license}", color = GlacialCyan)
            CaveChip("Identity and prompt", identity) { identity = !identity }
            Text("${s.stationName} → ${pack.stationName} · ${pack.frequency} · ${pack.language} · ${pack.edginess}/10")
            Text(pack.customSystemPrompt, color = TextMuted)
            CaveChip("Replace shifts", roster) { roster = !roster }
            Text(diff.personaChanges.joinToString(" · "))
            if (roster)Text("Unmatched DJs will be disabled. Undo is available during this session.", color = ArmedAmber)
            Row {
                Button(enabled = identity || roster, onClick = {
                    choice = null
                    scope.launch {
                        message =
                            runCatching {
                                graph.packs.apply(pack, reviewed, identity, roster)
                                "Applied"
                            }.getOrDefault("Station changed. Review again.")
                    }
                }) { Text("Apply pack") }
                TextButton(onClick = { choice = null }) { Text("Cancel") }
            }
        }
        if (undo) {
            TextButton(onClick = {
                scope.launch {
                    message =
                        runCatching {
                            graph.packs.revert()
                            "Restored"
                        }.getOrDefault("Newer edits prevented undo")
                }
            }) { Text("Undo pack") }
        }
        if (message.isNotEmpty())Text(message)
    }
}

@Composable private fun MemoryPanel(
    graph: AppContainer,
    s: StationSettings,
    people: List<DjPersona>,
) {
    var target by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var lore by remember { mutableStateOf(s.houseLore.joinToString("\n")) }
    var dictionary by remember { mutableStateOf(s.ttsPronunciations.entries.joinToString("\n") { it.key + "=" + it.value }) }
    var limit by remember { mutableStateOf(s.voiceBudgetSecPer30Min.toString()) }
    var status by remember { mutableStateOf("") }
    CaveCard {
        Text("DJ memory", fontWeight = FontWeight.Bold)
        CaveChip("Hourly debate · two DJs", s.debateEnabled) { graph.settingsRepo.update { it.copy(debateEnabled = !it.debateEnabled) } }
        Text("Pass a note to the next shift. Approved text may be sent to your configured provider.", color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            people.filter { it.enabled }.forEach { dj -> CaveChip(dj.name, dj.name == target) { target = dj.name } }
        }
        OutlinedTextField(note, { note = it.take(200) }, label = { Text("Handover note") })
        Button(enabled = target.isNotBlank() && note.isNotBlank(), onClick = {
            graph.storage.djMemory.saveApprovedHandoverNote(
                graph.director.state.value.activePersona
                    ?.name ?: "Studio",
                target,
                note,
            )
            note = ""
            status = "Note approved for $target"
        }) { Text("Approve note") }
        OutlinedTextField(lore, { lore = it.take(1200) }, label = { Text("Station lore · one per line") })
        OutlinedTextField(dictionary, { dictionary = it.take(2000) }, label = { Text("Pronunciation · word=sound") })
        OutlinedTextField(limit, { limit = it.take(4) }, label = { Text("Voice seconds per half hour") })
        val valid =
            dictionary.lines().filter { it.isNotBlank() }.all {
                '=' in it &&
                    it.substringBefore('=').isNotBlank() &&
                    it.substringAfter('=').isNotBlank()
            }
        Button(enabled = valid && (limit.toIntOrNull() ?: 0) in 1..1800, onClick = {
            graph.settingsRepo.update {
                it.copy(
                    houseLore = lore.lines().filter { line -> line.isNotBlank() },
                    ttsPronunciations =
                        dictionary.lines().filter { line -> line.isNotBlank() }.associate { line ->
                            line.substringBefore('=').trim() to
                                line.substringAfter('=').trim()
                        },
                    voiceBudgetSecPer30Min = limit.toInt(),
                )
            }
            status = "Saved"
        }) { Text("Save voice rules") }
        if (status.isNotBlank())Text(status, color = GlacialCyan)
    }
}
