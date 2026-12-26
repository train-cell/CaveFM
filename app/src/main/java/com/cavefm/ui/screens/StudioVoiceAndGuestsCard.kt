package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.OutputCategory
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

/**
 * NEW-18: Per-output voice & ducking calibration with normalized lowercase keys,
 * spoken preview auto-stop on output change, Undo & Reset.
 */
@Composable
internal fun VoiceProfilesCard(
    settings: StationSettings,
    activeCategory: OutputCategory,
    onUpdateVoiceProfile: (String, Float?) -> Unit,
    onUpdateDuckProfile: (String, Float?) -> Unit,
    onPreviewProfile: (String) -> Unit,
    onStopPreview: () -> Unit,
) {
    var selected by remember {
        val initial = if (activeCategory == OutputCategory.UNKNOWN) OutputCategory.SPEAKER else activeCategory
        mutableStateOf(initial.name.lowercase())
    }
    var previousVoice by remember(selected) { mutableStateOf<Float?>(null) }
    var previousDuck by remember(selected) { mutableStateOf<Float?>(null) }
    LaunchedEffect(activeCategory) { onStopPreview() }

    val curVoice = settings.voiceProfiles[selected] ?: settings.voiceProfiles[selected.uppercase()] ?: 0f
    val curDuck = settings.duckProfiles[selected] ?: settings.duckProfiles[selected.uppercase()] ?: 0f
    CaveCard {
        Text(
            stationCopy(
                "Ρύθμιση φωνής ανά έξοδο · Ενεργή: ${outputCategoryLabel(activeCategory)}",
                "Per-output voice profile · Active: ${outputCategoryLabel(activeCategory)}",
            ),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(OutputCategory.HEADPHONES, OutputCategory.SPEAKER, OutputCategory.BLUETOOTH).forEach { cat ->
                val key = cat.name.lowercase()
                CaveChip(outputCategoryLabel(cat), selected == key) { selected = key }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stationCopy("Φωνή: ", "Voice: ") + "%+.1f dB".format(curVoice), Modifier.weight(1f), color = GlacialCyan)
            CaveChip("-1 dB", false) {
                previousVoice = curVoice
                onUpdateVoiceProfile(selected, (curVoice - 1f).coerceIn(-6f, 6f))
            }
            CaveChip("+1 dB", false) {
                previousVoice = curVoice
                onUpdateVoiceProfile(selected, (curVoice + 1f).coerceIn(-6f, 6f))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stationCopy("Μείωση μουσικής: ", "Music ducking: ") + "%+.1f dB".format(curDuck), Modifier.weight(1f), color = TextMuted)
            CaveChip("-2 dB", false) {
                previousDuck = curDuck
                onUpdateDuckProfile(selected, (curDuck - 2f).coerceIn(-12f, 12f))
            }
            CaveChip("+2 dB", false) {
                previousDuck = curDuck
                onUpdateDuckProfile(selected, (curDuck + 2f).coerceIn(-12f, 12f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onPreviewProfile(selected) }) { Text(stationCopy("Δοκιμή φωνής", "Preview voice")) }
            if (previousVoice != null || previousDuck != null) {
                TextButton(onClick = {
                    previousVoice?.let { onUpdateVoiceProfile(selected, it) }
                    previousDuck?.let { onUpdateDuckProfile(selected, it) }
                    previousVoice = null
                    previousDuck = null
                }) { Text(stationCopy("Αναίρεση", "Undo")) }
            }
            TextButton(onClick = {
                onUpdateVoiceProfile(selected, null)
                onUpdateDuckProfile(selected, null)
            }) { Text(stationCopy("Επαναφορά", "Reset")) }
        }
    }
}

@Composable
internal fun outputCategoryLabel(cat: OutputCategory): String =
    when (cat) {
        OutputCategory.HEADPHONES -> stationCopy("Ακουστικά", "Headphones")
        OutputCategory.SPEAKER -> stationCopy("Ηχείο κινητού", "Phone speaker")
        OutputCategory.BLUETOOTH -> "Bluetooth"
        OutputCategory.UNKNOWN -> stationCopy("Βασική έξοδος", "Default output")
    }

/**
 * NEW-15: Private guest dedication review inbox with edit & BOTH sender + host AI-provider consent.
 * If the guest did not permit external AI processing, the host cannot override it (local-only path).
 */
@Composable
internal fun GuestInboxCard(
    guestDedications: List<GuestDedicationEntity>,
    onApprove: (Long, String, Boolean) -> Unit,
    onReject: (Long) -> Unit,
) {
    val pending = remember(guestDedications) { guestDedications.filter { it.status == "pending" } }
    if (pending.isEmpty()) return
    CaveCard {
        Text(
            stationCopy("Εισερχόμενες αφιερώσεις επισκεπτών (${pending.size})", "Guest dedications inbox (${pending.size})"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        pending.forEach { g ->
            var edited by remember(g.id) { mutableStateOf(g.message) }
            var hostAllowAi by remember(g.id) { mutableStateOf(false) }
            val effectiveAi = g.allowAiProvider && hostAllowAi
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    g.sender.ifBlank { stationCopy("Επισκέπτης", "Guest") },
                    fontSize = 12.sp,
                    color = MonitoringEmerald,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = edited,
                    onValueChange = { edited = it.take(240) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 3,
                )
                if (!g.allowAiProvider) {
                    Text(
                        stationCopy(
                            "Ο αποστολέας δεν έδωσε άδεια αποστολής σε εξωτερικό AI · επιτρέπεται μόνο τοπική διαδρομή.",
                            "Sender did not consent to external AI providers · local-only path only.",
                        ),
                        fontSize = 11.sp,
                        color = ArmedAmber,
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (g.allowAiProvider) {
                        CaveChip(
                            stationCopy("Αποστολή σε AI: ", "Allow AI: ") + if (hostAllowAi) "ON" else "OFF",
                            hostAllowAi,
                        ) { hostAllowAi = !hostAllowAi }
                    }
                    CaveChip(stationCopy("Έγκριση", "Approve"), false) { onApprove(g.id, edited.trim(), effectiveAi) }
                    CaveChip(stationCopy("Απόρριψη", "Reject"), false) { onReject(g.id) }
                }
            }
        }
    }
}

@Composable
internal fun PersonaCard(
    persona: DjPersona,
    auditioning: Boolean,
    onAudition: (DjPersona) -> Unit,
    onEdit: () -> Unit,
) {
    CaveCard {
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
