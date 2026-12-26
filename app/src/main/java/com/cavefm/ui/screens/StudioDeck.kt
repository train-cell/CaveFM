package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.ui.canTrigger
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.TactilePad
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel
import java.time.LocalDate
import java.time.ZoneId

@Composable fun BroadcasterStrip(
    vm: StationViewModel,
    state: StationUiState,
    personas: List<DjPersona>,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CaveChip(stringResource(R.string.auto_shift), state.broadcasterOverride == null) { vm.setBroadcaster(null) }
        personas.filter { it.enabled }.forEach { dj ->
            CaveChip(dj.name, state.broadcasterOverride == dj.name) { vm.setBroadcaster(dj.name) }
        }
    }
    state.activePersona?.let {
        Text(
            it.name + "  ·  " + it.voiceName + "  /  " + it.fxPreset.name.replace('_', ' '),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioDeck(
    vm: StationViewModel,
    state: StationUiState,
    pendingShoutouts: Int = 0,
    settings: com.cavefm.domain.model.StationSettings? = null,
    isQuiet: Boolean = false,
    onLiftQuiet: (() -> Unit)? = null,
) {
    var sheet by rememberSaveable { mutableStateOf(false) }

    val enabled = state.canTrigger(settings?.musicSource ?: "SPOTIFY", isQuiet)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TactilePad(stringResource(R.string.force_break), Modifier.weight(1f), enabled, BroadcastCrimson, vm::forceBreak)
            TactilePad(stringResource(R.string.stinger), Modifier.weight(1f), enabled, GlacialCyan, vm::dropStinger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TactilePad(stringResource(R.string.skit), Modifier.weight(1f), enabled, ArmedAmber, vm::playSkit)
            val badge = if (pendingShoutouts > 0) "  ·  $pendingShoutouts" else ""
            TactilePad(
                stringResource(R.string.shoutout) + badge,
                Modifier.weight(1f),
                !state.sending,
                MonitoringEmerald,
            ) { sheet = true }
        }
        if (settings?.musicSource == "DEMO") {
            Text(stringResource(R.string.demo_unavailable_reason), style = MaterialTheme.typography.bodySmall, color = TextMuted)
        } else if (isQuiet) {
            Text(
                stationCopy(
                    "Η λειτουργία «Μόνο μουσική» κρατά τις παρεμβάσεις κλειστές.",
                    "Music-only mode keeps manual DJ interventions paused.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = ArmedAmber,
            )
            onLiftQuiet?.let { lift ->
                TextButton(onClick = lift) {
                    Text(stationCopy("Άρση σίγασης για χειροκίνητη παρέμβαση", "Lift music-only to speak"))
                }
            }
        }
        if (state.phase == DirectorPhase.PRE_GENERATING) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (sheet) {
        ShoutoutComposerSheet(vm, state, settings) { sheet = false }
    }
}

/** Shared dedication composer (NEW-01 Listener access + NEW-14 air window + optional track target). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShoutoutComposerSheet(
    vm: StationViewModel,
    state: StationUiState,
    settings: com.cavefm.domain.model.StationSettings?,
    onDismiss: () -> Unit,
) {
    val greek =
        androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            .language == "el"
    var sender by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var winTomorrow by rememberSaveable { mutableStateOf(false) }
    var winStart by rememberSaveable { mutableStateOf("") }
    var winEnd by rememberSaveable { mutableStateOf("") }
    var targetNext by rememberSaveable { mutableStateOf(false) }
    var targetUri by rememberSaveable { mutableStateOf("") }
    var winError by rememberSaveable { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.shoutout), style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                sender,
                { sender = it.take(60) },
                Modifier.fillMaxWidth(),
                enabled = !state.sending,
                singleLine = true,
                label = { Text(stringResource(R.string.sender)) },
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.roast_day, R.string.roast_traffic, R.string.roast_friends).forEach {
                    val label = stringResource(it)
                    CaveChip(label, false) { if (!state.sending) message = (message + " " + label).trim().take(240) }
                }
            }
            OutlinedTextField(
                message,
                { message = it.take(240) },
                Modifier.fillMaxWidth(),
                enabled = !state.sending,
                minLines = 2,
                label = { Text(stringResource(R.string.message) + "  ${message.length}/240") },
            )
            state.shoutoutError?.let { Text(it, color = BroadcastCrimson) }
            // NEW-14: optional track target combined with optional air window.
            state.nextTrack?.let { nxt ->
                CaveChip(
                    stationCopy("Στόχος: ${nxt.name}", "Target: ${nxt.name}"),
                    targetNext,
                ) {
                    targetNext = !targetNext
                    targetUri = if (targetNext) nxt.id else ""
                }
            }
            OutlinedTextField(
                targetUri,
                {
                    targetUri = it.take(120)
                    targetNext = targetUri == state.nextTrack?.id
                },
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stationCopy("Στόχος τραγουδιού ID/URI (προαιρετικό)", "Target track ID/URI (optional)")) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaveChip(stationCopy("Σήμερα", "Today"), !winTomorrow) { winTomorrow = false }
                CaveChip(stationCopy("Αύριο", "Tomorrow"), winTomorrow) { winTomorrow = true }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    winStart,
                    {
                        winStart = it.take(5)
                        winError = null
                    },
                    Modifier.weight(1f),
                    label = { Text(stationCopy("Από HH:mm", "From HH:mm")) },
                    singleLine = true,
                )
                OutlinedTextField(
                    winEnd,
                    {
                        winEnd = it.take(5)
                        winError = null
                    },
                    Modifier.weight(1f),
                    label = { Text(stationCopy("Έως HH:mm", "To HH:mm")) },
                    singleLine = true,
                )
            }
            if (winStart.isNotBlank() && winEnd.isNotBlank()) {
                Text(
                    stationCopy(
                        "Προγραμματισμένο παράθυρο: $winStart–$winEnd (${settings?.timezone ?: "Europe/Athens"})",
                        "Scheduled window: $winStart–$winEnd (${settings?.timezone ?: "Europe/Athens"})",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = GlacialCyan,
                )
            }
            winError?.let { Text(it, color = BroadcastCrimson, style = MaterialTheme.typography.bodySmall) }
            Button(
                onClick = {
                    val parsed = parseDedicationWindow(winStart, winEnd, winTomorrow, settings?.timezone ?: "Europe/Athens", greek)
                    if (parsed.error != null) {
                        winError = parsed.error
                        return@Button
                    }
                    vm.sendShoutout(
                        sender = sender,
                        message = message,
                        onSaved = {
                            message = ""
                            winStart = ""
                            winEnd = ""
                            targetUri = ""
                            targetNext = false
                            winError = null
                            onDismiss()
                        },
                        windowStartMs = parsed.startMs,
                        windowEndMs = parsed.endMs,
                        requestedTrackUri = targetUri.trim().takeIf { it.isNotBlank() },
                    )
                },
                enabled = message.isNotBlank() && !state.sending,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.enqueue)) }
            if (state.lastShoutoutId > 0L) {
                TextButton(onClick = { vm.undoLastShoutout() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.undo_shoutout))
                }
            }
        }
    }
}

internal data class ParsedWindow(
    val startMs: Long? = null,
    val endMs: Long? = null,
    val error: String? = null,
)

/** NEW-14: Parses optional [From, To) in station timezone with overnight wrap & strict validation. */
internal fun parseDedicationWindow(
    from: String,
    to: String,
    tomorrow: Boolean,
    zoneIdStr: String,
    greek: Boolean = false,
): ParsedWindow {
    val f = from.trim()
    val t = to.trim()
    if (f.isEmpty() && t.isEmpty()) return ParsedWindow()
    if (f.isEmpty() || t.isEmpty()) {
        return ParsedWindow(
            error = if (greek) "Συμπλήρωσε και ώρα έναρξης και λήξης (HH:mm)." else "Provide both From and To times (HH:mm).",
        )
    }
    val rx = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")
    val mf =
        rx.matchEntire(f) ?: return ParsedWindow(
            error = if (greek) "Μη έγκυρη ώρα έναρξης (χρήση HH:mm)." else "Invalid start time (use HH:mm).",
        )
    val mt =
        rx.matchEntire(t) ?: return ParsedWindow(
            error = if (greek) "Μη έγκυρη ώρα λήξης (χρήση HH:mm)." else "Invalid end time (use HH:mm).",
        )
    val zone = runCatching { ZoneId.of(zoneIdStr) }.getOrDefault(ZoneId.of("Europe/Athens"))
    val baseDate = LocalDate.now(zone).plusDays(if (tomorrow) 1L else 0L)
    val startZdt = baseDate.atTime(mf.groupValues[1].toInt(), mf.groupValues[2].toInt()).atZone(zone)
    var endZdt = baseDate.atTime(mt.groupValues[1].toInt(), mt.groupValues[2].toInt()).atZone(zone)
    if (!endZdt.isAfter(startZdt)) endZdt = endZdt.plusDays(1L)
    return ParsedWindow(startMs = startZdt.toInstant().toEpochMilli(), endMs = endZdt.toInstant().toEpochMilli())
}
