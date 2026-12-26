package com.cavefm.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.radio.HourRehearsalSimulator
import com.cavefm.radio.PipelineStage
import com.cavefm.radio.PipelineStepperState
import com.cavefm.radio.RehearsalSlot
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

/** Compact 4-step live pipeline stepper (`UI-08`): Script -> Voice -> DSP -> On Air. */
@Composable
fun PipelineStepperCard(state: PipelineStepperState) {
    if (state.stage == PipelineStage.IDLE) return
    val steps =
        listOf(
            "Script" to PipelineStage.SCRIPT,
            "Voice" to PipelineStage.VOICE,
            "DSP" to PipelineStage.DSP,
            "On Air" to PipelineStage.PLAY,
        )
    CaveCard {
        Text("LIVE PIPELINE · ${state.breakId.ifBlank { "preview" }}", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.filter { !state.isPrebuilt || it.second == PipelineStage.PLAY }.forEach { (name, stage) ->
                val label = if (state.ready && stage == PipelineStage.PLAY)"Ready" else name
                val done = state.stage.ordinal > stage.ordinal && state.stage != PipelineStage.FAILED
                val active = state.stage == stage
                val marker =
                    if (done) {
                        "✓"
                    } else if (active) {
                        "●"
                    } else {
                        "○"
                    }
                val color =
                    if (done) {
                        MonitoringEmerald
                    } else if (active) {
                        GlacialCyan
                    } else {
                        TextMuted
                    }
                val timing =
                    when {
                        stage == PipelineStage.SCRIPT && !state.isPrebuilt && state.scriptMs != null -> " ${state.scriptMs}ms"
                        stage == PipelineStage.VOICE && state.voiceMs != null -> " ${state.voiceMs}ms"
                        stage == PipelineStage.DSP && state.dspMs != null -> " ${state.dspMs}ms"
                        else -> ""
                    }
                Text("$marker $label$timing", color = color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
        if (state.isPrebuilt)Text("Local WAV", color = ArmedAmber)
        val models = listOfNotNull(state.scriptModel, state.voiceModel)
        if (models.isNotEmpty())Text(models.joinToString(" → "), style = MaterialTheme.typography.labelMedium, color = TextMuted)
        state.errorReason?.let { Text("Error: $it", color = BroadcastCrimson, fontSize = 12.sp) }
    }
}

/** Next-Hour Rehearsal Simulator (`A10`): deterministic FormatClock preview with zero API/DB writes. */
@Composable
fun HourRehearsalCard(
    personas: List<DjPersona>,
    config: FormatClockConfig,
    pendingShoutouts: Int,
    stationHour: Int =
        java.time.LocalTime
            .now()
            .hour,
    columnConfigs: List<com.cavefm.radio.ColumnConfig> = emptyList(),
) {
    var slots by remember { mutableStateOf<List<RehearsalSlot>>(emptyList()) }
    var selectedIdx by remember { mutableStateOf<Int?>(null) }
    CaveCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("NEXT-HOUR REHEARSAL", style = MaterialTheme.typography.labelLarge, color = TextMuted)
            TextButton(onClick = {
                slots =
                    HourRehearsalSimulator.simulateHour(
                        startHour = stationHour,
                        trackDurationsSec = List(18) { 200 },
                        personas = personas,
                        config = config,
                        pendingShoutouts = pendingShoutouts,
                        seed = 1088L,
                        columnConfigs = columnConfigs,
                    )
                selectedIdx = null
            }) { Text(if (slots.isEmpty()) "Run Rehearsal" else "Re-run") }
        }
        if (slots.isEmpty()) {
            Text(
                "Simulate an hour with 18 sample tracks. No API calls or station changes.",
                color = TextMuted,
                fontSize = 12.sp,
            )
        } else {
            slots.forEachIndexed { idx, slot ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { selectedIdx = if (selectedIdx == idx) null else idx },
                ) {
                    Text(
                        "+${"%02d".format(slot.minuteOffset)}m · ${slot.djName} · ${slot.segment.name.replace('_', ' ')}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GlacialCyan,
                    )
                    if (selectedIdx == idx) {
                        Text(slot.explanation, fontSize = 12.sp, color = TextMuted)
                    }
                }
            }
        }
    }
}

/** Local shoutout inbox (`A08` / FIX-22 / NEW-14): shared status, conditional Retry & reschedule. */
@Composable
fun ShoutoutInboxCard(
    pending: List<ShoutoutEntity>,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    stationState: com.cavefm.ui.viewmodel.StationUiState? = null,
    onRescheduleExpired: ((Long) -> Unit)? = null,
    activeCount: Int = pending.size,
) {
    if (pending.isEmpty()) return
    val nowMs = System.currentTimeMillis()
    CaveCard {
        Text(
            stationCopy("ΟΥΡΑ ΑΦΙΕΡΩΣΕΩΝ ($activeCount ενεργές)", "SHOUTOUT QUEUE ($activeCount active)"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        pending.forEachIndexed { index, item ->
            val status =
                com.cavefm.radio.ShoutoutStatusResolver.resolve(
                    item = item,
                    armed = stationState?.armed,
                    speaking = stationState?.speaking,
                    outputLost = stationState?.outputLost == true,
                    muted = stationState?.muted == true,
                    nowMs = nowMs,
                )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "#${index + 1} · ${item.sender.ifBlank { "Listener" }}: ${item.message}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(shoutoutStatusLabel(status, item.failure), fontSize = 11.sp, color = ArmedAmber)
                item.requestedTrackUri?.let {
                    Text("Target: $it", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = GlacialCyan)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaveChip("Cancel", false) { onCancel(item.id) }
                    if (status == com.cavefm.radio.ShoutoutDisplayStatus.EXPIRED && onRescheduleExpired != null) {
                        CaveChip(stationCopy("+15λ", "+15m"), false) { onRescheduleExpired(item.id) }
                    } else if (com.cavefm.radio.ShoutoutStatusResolver
                            .canRetry(status)
                    ) {
                        CaveChip("Retry", false) { onRetry(item.id) }
                    }
                }
            }
        }
    }
}
