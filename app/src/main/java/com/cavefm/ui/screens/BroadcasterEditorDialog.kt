package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LanguageMode
import com.cavefm.radio.GEMINI_VOICE_CATALOG
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.shiftMap
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.validShift

private val EDITABLE_FX =
    listOf(FxPreset.FM_BROADCAST, FxPreset.PIRATE_GRITTY, FxPreset.LATE_NIGHT_INTIMATE, FxPreset.CLEAN_STUDIO)
private const val DEFAULT_NEW_DIRECTORS_NOTE =
    "Natural Athenian pirate-radio delivery, close to the mic, sharp deadpan timing and warm attitude."
private const val DEFAULT_NEW_SYSTEM_PROMPT =
    "Caustic underground FM DJ broadcasting live from Athens. Roast modern absurdities, react to the " +
        "exact track/weather/time with authentic spoken Greek & English slang, zero corporate radio clichés."

/** Modal dialog to create or edit a broadcaster persona in Room. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BroadcasterEditorDialog(
    initial: DjPersona?,
    personas: List<DjPersona>,
    onAudition: (DjPersona) -> Unit,
    auditioning: Boolean,
    auditionResult: String?,
    onDismiss: () -> Unit,
    onSave: (DjPersona) -> Unit,
    onDelete: ((DjPersona) -> Unit)? = null,
    onCompare: ((DjPersona) -> Unit)? = null,
    preview: com.cavefm.radio.PipelineStepperState = com.cavefm.radio.PipelineStepperState(),
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var subtitle by remember { mutableStateOf(initial?.subtitle.orEmpty()) }
    var startHour by remember { mutableStateOf((initial?.startHour ?: 7).toString()) }
    var endHour by remember { mutableStateOf((initial?.endHour ?: 15).toString()) }
    var voice by remember { mutableStateOf(initial?.voiceName ?: "Charon") }
    var fx by remember { mutableStateOf(initial?.fxPreset ?: FxPreset.FM_BROADCAST) }
    var language by remember { mutableStateOf(initial?.languageOverride) }
    var directorsNote by remember { mutableStateOf(initial?.directorsNote ?: DEFAULT_NEW_DIRECTORS_NOTE) }
    var styleRules by remember { mutableStateOf(initial?.styleRules ?: DEFAULT_NEW_SYSTEM_PROMPT) }

    var deleting by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    val draft =
        (initial ?: DjPersona(name = "")).copy(
            name = name.trim(),
            subtitle = subtitle.trim(),
            startHour = startHour.toIntOrNull() ?: -1,
            endHour = endHour.toIntOrNull() ?: -1,
            voiceName = voice,
            fxPreset = fx,
            languageOverride = language,
            directorsNote = directorsNote.trim(),
            styleRules = styleRules.trim(),
        )
    val roster = personas.filterNot { it.id == initial?.id } + draft
    val issue = shiftMap(roster).any { it.size != 1 }
    if (deleting && initial != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete " + initial.name + "?") },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
            confirmButton = { Button(onClick = { onDelete?.invoke(initial) }) { Text("Delete") } },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (initial == null)"New Broadcaster" else "Edit " + initial.name, style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(value = name, onValueChange = {
                name = it
            }, label = { Text("DJ Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = subtitle, onValueChange = {
                subtitle = it
            }, label = { Text("Subtitle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = startHour, onValueChange = {
                    startHour = it.filter(Char::isDigit).take(2)
                }, label = { Text("Start Hr") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = endHour, onValueChange = {
                    endHour = it.filter(Char::isDigit).take(2)
                }, label = { Text("End Hr") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            CaveChip("24h", startHour == "0" && endHour == "24") {
                startHour = "0"
                endHour = "24"
            }
            ShiftStrip(roster)
            if (!validShift(draft)) Text("Enter a name and a valid shift · 00–24", color = BroadcastCrimson)
            val voiceDesc = GEMINI_VOICE_CATALOG.firstOrNull { it.first == voice }?.second ?: "Custom Voice"
            Text("Voice · $voice — $voiceDesc", color = GlacialCyan)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GEMINI_VOICE_CATALOG.forEach { (v, desc) ->
                    CaveChip("$v ($desc)", v == voice) { voice = v }
                }
            }
            Text("FX · " + fx.name.replace('_', ' '), color = GlacialCyan)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EDITABLE_FX.forEach { f -> CaveChip(f.name.replace('_', ' '), f == fx) { fx = f } }
            }
            Button(onClick = { onAudition(draft) }, enabled = validShift(draft) && !auditioning) { Text("Test Voice · " + voice) }
            if (onCompare != null && preview.stage == com.cavefm.radio.PipelineStage.DONE) {
                val original = remember(preview) { fx }
                Text(stationCopy("Ίδια ηχογράφηση · άλλαξε μόνο FX", "Same take · change only FX"), color = TextMuted)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(enabled = !auditioning, onClick = { onCompare(draft.copy(fxPreset = original)) }) {
                        Text(
                            "A · " + original.name,
                        )
                    }
                    TextButton(enabled = !auditioning, onClick = { onCompare(draft) }) { Text("B · " + fx.name) }
                }
            }
            PipelineStepperCard(preview)
            auditionResult?.let { Text(it, color = TextMuted) }
            Text("Language: ${language?.name ?: "STATION DEFAULT"}", fontSize = 12.sp, color = GlacialCyan)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { language = null }) {
                    Text(
                        "DEF",
                        fontSize = 11.sp,
                        color =
                            if (language ==
                                null
                            ) {
                                GlacialCyan
                            } else {
                                TextMuted
                            },
                    )
                }
                LanguageMode.entries.forEach { mode ->
                    TextButton(onClick = { language = mode }) {
                        Text(
                            mode.name,
                            fontSize = 11.sp,
                            color =
                                if (language ==
                                    mode
                                ) {
                                    GlacialCyan
                                } else {
                                    TextMuted
                                },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = styleRules,
                onValueChange = { styleRules = it },
                label = { Text("DJ System Prompt (live generation)") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = directorsNote,
                onValueChange = { directorsNote = it },
                label = { Text("Voice Director's Note (TTS delivery)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (initial != null &&
                    !initial.isDefault &&
                    onDelete != null
                ) {
                    TextButton(onClick = { deleting = true }) { Text("Delete", color = BroadcastCrimson) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(enabled = validShift(draft), onClick = { if (issue)confirmed = true else onSave(draft) }) { Text("Save") }
            }
        }
    }
    if (confirmed) {
        AlertDialog(
            onDismissRequest = { confirmed = false },
            title = { Text("Keep schedule gaps or overlaps?") },
            text = { ShiftStrip(roster) },
            confirmButton = {
                Button(onClick = {
                    onSave(draft)
                }) { Text("Save anyway") }
            },
            dismissButton = { TextButton(onClick = { confirmed = false }) { Text("Review") } },
        )
    }
}
