package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.radio.AssetCounts
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted

/** Broadcaster roster (with CRUD + Test Voice) and Studio Asset Factory. */
@Composable
fun StudioScreen(
    personas: List<DjPersona>,
    assetCounts: AssetCounts,
    building: Boolean,
    buildProgress: Pair<String, Float>?,
    onBuildMissing: () -> Unit,
    onCancelBuild: () -> Unit,
    onRegenerate: (PrebuiltScript) -> Unit,
    onPreviewScript: (PrebuiltScript) -> Unit,
    onAudition: (DjPersona) -> Unit,
    onSavePersona: (DjPersona) -> Unit,
    onDeletePersona: (DjPersona) -> Unit,
    auditioning: Boolean = false,
    auditionResult: String?,
) {
    var editing by remember { mutableStateOf<DjPersona?>(null) }
    var creating by remember { mutableStateOf(false) }
    var showAssets by remember { mutableStateOf(false) }

    if (creating || editing != null) {
        BroadcasterEditorDialog(
            initial = editing,
            onDismiss = {
                creating = false
                editing = null
            },
            onSave = { persona ->
                onSavePersona(persona)
                creating = false
                editing = null
            },
            onDelete = { persona ->
                onDeletePersona(persona)
                editing = null
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { ScreenHeading("Studio", "Broadcasters & pre-rendered assets") }
                Button(onClick = { creating = true }) { Text("+ New DJ") }
            }
        }
        item {
            StudioCard {
                Text("ASSET FACTORY", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                KeyValue("SFX", "${assetCounts.sfx}/3")
                KeyValue("Stingers", "${assetCounts.stingers}/15")
                KeyValue("Parody Skits", "${assetCounts.skits}/10")
                KeyValue("Fallbacks", "${assetCounts.fallbacks}/10")
                if (building && buildProgress != null) {
                    LinearProgressIndicator(progress = { buildProgress.second }, modifier = Modifier.fillMaxWidth())
                }
                buildProgress?.let {
                    Text(it.first, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBuildMissing, enabled = !building) { Text("Build Missing") }
                    if (building) {
                        TextButton(onClick = onCancelBuild) { Text("Cancel") }
                    } else {
                        TextButton(onClick = { showAssets = !showAssets }) {
                            Text(if (showAssets) "Hide Assets" else "Browse Assets")
                        }
                    }
                }
            }
        }
        if (showAssets) {
            val scripts = DefaultStationBible.stingers + DefaultStationBible.parodySkits + DefaultStationBible.offlineFallbacks
            items(scripts, key = { "${it.segmentType}_${it.id}" }) { script ->
                StudioCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                script.title,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(script.text, fontSize = 12.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onPreviewScript(script) }) { Text("Play") }
                        TextButton(onClick = { onRegenerate(script) }) { Text("Regen") }
                    }
                }
            }
        }
        if (auditioning || auditionResult != null) {
            item {
                StudioCard {
                    if (auditioning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    auditionResult?.let {
                        Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = GlacialCyan)
                    }
                }
            }
        }
        items(personas, key = { it.id }) { persona ->
            PersonaCard(persona, auditioning, onAudition, onEdit = { editing = persona })
        }
    }
}

@Composable
private fun PersonaCard(
    persona: DjPersona,
    auditioning: Boolean,
    onAudition: (DjPersona) -> Unit,
    onEdit: () -> Unit,
) {
    StudioCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(persona.name, fontWeight = FontWeight.Bold)
                Text(persona.subtitle, fontSize = 12.sp, color = TextMuted)
            }
            TextButton(onClick = { onAudition(persona) }, enabled = !auditioning) {
                Text(if (auditioning) "Working…" else "Test Voice")
            }
            TextButton(onClick = onEdit) { Text("Edit") }
        }
        KeyValue("Shift", "${persona.startHour}:00–${persona.endHour}:00")
        KeyValue("Voice", persona.voiceName)
        KeyValue("FX", persona.fxPreset.name)
        persona.assignedPlaylistName?.let { KeyValue("Playlist", it, GlacialCyan) }
    }
}
