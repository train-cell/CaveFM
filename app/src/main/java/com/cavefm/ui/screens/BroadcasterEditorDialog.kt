package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted

private val GEMINI_VOICES = listOf("Charon", "Fenrir", "Puck", "Orus", "Enceladus", "Aoede", "Kore", "Leda", "Zephyr")
private val EDITABLE_FX =
    listOf(FxPreset.FM_BROADCAST, FxPreset.PIRATE_GRITTY, FxPreset.LATE_NIGHT_INTIMATE, FxPreset.CLEAN_STUDIO)
private const val DEFAULT_NEW_DIRECTORS_NOTE =
    "Natural Athenian pirate-radio delivery, close to the mic, sharp deadpan timing and warm attitude."
private const val DEFAULT_NEW_SYSTEM_PROMPT =
    "Caustic underground FM DJ broadcasting live from Athens. Roast modern absurdities, react to the " +
        "exact track/weather/time with authentic spoken Greek & English slang, zero corporate radio clichés."

/** Modal dialog to create or edit a broadcaster persona in Room. */
@Composable
fun BroadcasterEditorDialog(
    initial: DjPersona?,
    onDismiss: () -> Unit,
    onSave: (DjPersona) -> Unit,
    onDelete: ((DjPersona) -> Unit)? = null,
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Broadcaster" else "Edit ${initial.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                Text("Voice: $voice", fontSize = 12.sp, color = GlacialCyan)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GEMINI_VOICES.take(5).forEach { v ->
                        TextButton(onClick = { voice = v }) {
                            Text(
                                v.take(4),
                                fontSize = 11.sp,
                                color =
                                    if (v ==
                                        voice
                                    ) {
                                        GlacialCyan
                                    } else {
                                        TextMuted
                                    },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GEMINI_VOICES.drop(5).forEach { v ->
                        TextButton(onClick = { voice = v }) {
                            Text(
                                v.take(4),
                                fontSize = 11.sp,
                                color =
                                    if (v ==
                                        voice
                                    ) {
                                        GlacialCyan
                                    } else {
                                        TextMuted
                                    },
                            )
                        }
                    }
                }
                Text("FX Preset: ${fx.name}", fontSize = 12.sp, color = GlacialCyan)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    EDITABLE_FX.forEach { preset ->
                        TextButton(onClick = { fx = preset }) {
                            Text(preset.name.take(6), fontSize = 10.sp, color = if (preset == fx) GlacialCyan else TextMuted)
                        }
                    }
                }
                Text("Language: ${language?.name ?: "STATION DEFAULT"}", fontSize = 12.sp, color = GlacialCyan)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    val base = initial ?: DjPersona(name = name.trim())
                    onSave(
                        base.copy(
                            name = name.trim(),
                            subtitle = subtitle.trim(),
                            startHour = (startHour.toIntOrNull() ?: 7).coerceIn(0, 23),
                            endHour = (endHour.toIntOrNull() ?: 15).coerceIn(0, 23),
                            voiceName = voice,
                            fxPreset = fx,
                            languageOverride = language,
                            directorsNote = directorsNote.trim(),
                            styleRules = styleRules.trim(),
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (initial != null && !initial.isDefault && onDelete != null) {
                    TextButton(onClick = { onDelete(initial) }) { Text("Delete", color = BroadcastCrimson) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
