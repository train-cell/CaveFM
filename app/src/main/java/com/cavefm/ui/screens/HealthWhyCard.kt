package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.BreakEvent
import com.cavefm.radio.SymbolicIncidentReplayer
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * NEW-20: Full local decision timeline answering "Why didn't the DJ speak?",
 * covering pre-breakId rejections through final outcomes, with timestamp/deadline/output/budget,
 * clear history, symbolic IncidentReplayer, and safe redacted export.
 */
@Composable
internal fun WhyNotAiredCard(
    events: List<BreakEvent>,
    decisions: List<BreakDecisionEntity> = emptyList(),
    queueDrops: Map<String, Int> = emptyMap(),
    timezone: String = "Europe/Athens",
    onClearTimeline: (() -> Unit)? = null,
) {
    val greek = LocalConfiguration.current.locales[0].language == "el"
    val fmt =
        remember(
            timezone,
        ) { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.of("UTC"))) }
    val lastDecision = decisions.firstOrNull { it.outcome != "aired" }
    val lastEvent = events.firstOrNull { it.automatic && it.status != "aired" }
    var showAll by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf<String?>(null) }
    var replaySummary by remember { mutableStateOf<SymbolicIncidentReplayer.ReplaySummary?>(null) }

    CaveCard {
        Text(stationCopy("ΓΙΑΤΙ ΔΕΝ ΑΚΟΥΣΤΗΚΕ Ο DJ;", "WHY DIDN’T THE DJ SPEAK?"), fontWeight = FontWeight.Bold)
        if (lastDecision == null && lastEvent == null && queueDrops.isEmpty()) {
            Text(
                stationCopy(
                    "Δεν υπάρχει πρόσφατη απόρριψη ή χαμένη παρέμβαση.",
                    "No recent missed or rejected DJ breaks.",
                ),
                color = TextMuted,
                fontSize = 12.sp,
            )
            return@CaveCard
        }
        val reason = lastDecision?.reason ?: lastEvent?.reason ?: if (queueDrops.isNotEmpty()) "telemetry_gap" else "unknown"
        val outcome = lastDecision?.outcome ?: lastEvent?.status ?: "unknown"
        val atMs = lastDecision?.createdAtEpochMs ?: lastEvent?.startedMs
        atMs?.let { KeyValue(stationCopy("Ώρα", "Time"), fmt.format(Instant.ofEpochMilli(it))) }
        KeyValue("Break", lastDecision?.breakId ?: lastEvent?.breakId ?: "pre-break")
        KeyValue(stationCopy("Αποτέλεσμα", "Outcome"), outcome)
        KeyValue(stationCopy("Αιτία", "Reason"), reason)
        lastDecision?.source?.takeIf { it.isNotBlank() }?.let { KeyValue(stationCopy("Πηγή", "Source"), it) }
        lastDecision?.outputState?.takeIf { it.isNotBlank() }?.let { KeyValue(stationCopy("Έξοδος", "Output"), it) }
        lastDecision?.deadlineMs?.let { KeyValue(stationCopy("Προθεσμία", "Deadline"), fmt.format(Instant.ofEpochMilli(it))) }
        lastDecision?.readyMs?.let { KeyValue(stationCopy("Έτοιμο στις", "Ready at"), fmt.format(Instant.ofEpochMilli(it))) }
        lastDecision?.voiceBudgetUsedSec?.let { KeyValue(stationCopy("Όριο φωνής", "Voice budget"), "%.0fs".format(it)) }
        lastEvent?.marginMs?.let { KeyValue(stationCopy("Περιθώριο", "Margin"), "$it ms") }
        if (queueDrops.isNotEmpty()) {
            KeyValue(stationCopy("Κενό τηλεμετρίας", "Telemetry gap"), queueDrops.toString(), ArmedAmber)
        }
        Text(
            stationCopy("Επόμενο βήμα: ", "Next step: ") + explainNextStep(reason, outcome, greek),
            color = ArmedAmber,
            fontSize = 12.sp,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (decisions.size > 1 || events.size > 1) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) stationCopy("Απόκρυψη", "Hide timeline") else stationCopy("Χρονογραμμή", "Timeline"))
                }
            }
            lastDecision?.let { d ->
                TextButton(onClick = { replaySummary = SymbolicIncidentReplayer.replay(d) }) {
                    Text(stationCopy("Αναπαραγωγή", "Replay"))
                }
            }
            TextButton(onClick = { exportPreview = buildRedactedTimelineReport(decisions, events, queueDrops) }) {
                Text(stationCopy("Ασφαλής εξαγωγή", "Safe export"))
            }
            onClearTimeline?.let { clear ->
                if (decisions.isNotEmpty()) {
                    TextButton(onClick = clear) { Text(stationCopy("Διαγραφή", "Clear")) }
                }
            }
        }
        replaySummary?.let { rep ->
            Text(rep.explanation, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MonitoringEmerald)
        }
        if (showAll) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                decisions.take(12).forEach { d ->
                    Text(
                        "${fmt.format(
                            Instant.ofEpochMilli(d.createdAtEpochMs),
                        )} · ${d.outcome} · ${d.reason} · ${d.source} (${d.breakId ?: "pre"})",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = GlacialCyan,
                    )
                }
            }
        }
    }

    exportPreview?.let { report ->
        AlertDialog(
            onDismissRequest = { exportPreview = null },
            title = { Text(stationCopy("Εξαγωγή χρονογραμμής (χωρίς μυστικά)", "Redacted timeline export")) },
            text = {
                Text(
                    report,
                    Modifier.verticalScroll(rememberScrollState()),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            },
            confirmButton = { TextButton(onClick = { exportPreview = null }) { Text(stationCopy("Κλείσιμο", "Close")) } },
        )
    }
}

private fun explainNextStep(
    reason: String,
    outcome: String,
    greek: Boolean,
): String {
    fun pick(
        el: String,
        en: String,
    ) = if (greek) el else en
    return when {
        reason.contains("quiet", true) || reason.contains("music_only", true) ->
            pick(
                "Ενεργή λειτουργία Μόνο Μουσική — απενεργοποίησέ την από το On Air.",
                "Music-only / Quiet is active — turn it off on On Air.",
            )
        reason.contains("output_lost", true) || reason.contains("route", true) ->
            pick(
                "Έλεγξε την έξοδο ήχου στο On Air και πάτα επιβεβαίωση.",
                "Check audio output on On Air and confirm route.",
            )
        reason.contains("budget", true) ->
            pick(
                "Συμπληρώθηκε το όριο φωνής 30 λεπτών — ρύθμισέ το στο Στούντιο → DJ memory.",
                "30-min voice budget reached — adjust in Studio → DJ memory.",
            )
        reason.contains("quota", true) || reason.contains("429", true) || reason.contains("key", true) ->
            pick(
                "Όριο/σφάλμα κλειδιού AI — έλεγξε το Vault ή πρόσθεσε τοπικά fallback clips.",
                "AI quota/key error — inspect Vault or build local fallback clips.",
            )
        reason.contains("queue_changed", true) ->
            pick(
                "Άλλαξε η ουρά πριν την εκπομπή — η αφιέρωση μένει στην ουρά για το επόμενο τραγούδι.",
                "Queue changed before transition — dedication stays queued for next track.",
            )
        reason.contains("privacy", true) ->
            pick(
                "Ανακλήθηκε η κοινοποίηση metadata — η παραγωγή ακυρώθηκε με ασφάλεια.",
                "Metadata sharing revoked — generation was safely cancelled.",
            )
        reason.contains("offline", true) ->
            pick(
                "Αυστηρή λειτουργία offline — χρησιμοποιούνται μόνο τοπικά clips.",
                "Strict offline mode — only local clips are used.",
            )
        reason.contains("telemetry_gap", true) ->
            pick(
                "Καταγράφηκε κενό αποθήκευσης τηλεμετρίας — έλεγξε χώρο δίσκου.",
                "Telemetry storage gap detected — check free disk space.",
            )
        outcome == "planned" || reason.contains("deadline", true) ->
            pick(
                "Η παραγωγή δεν πρόλαβε την αλλαγή κομματιού — έλεγξε latency ή pre-gen trigger.",
                "Production missed track transition — check latency or pre-gen trigger.",
            )
        reason == "unknown" ->
            pick(
                "Άγνωστη αιτία (πιθανή διακοπή διεργασίας) — δες τα Logs.",
                "Unknown cause (possible process interruption) — inspect Logs.",
            )
        else -> pick("Δες το συμβάν στα Logs για πλήρη ανάλυση.", "Inspect the event in Logs for full details.")
    }
}

internal fun buildRedactedTimelineReport(
    decisions: List<BreakDecisionEntity>,
    events: List<BreakEvent>,
    queueDrops: Map<String, Int>,
): String =
    buildString {
        val stats = DeliveryMetrics.from(events)
        appendLine("CaveFM Decision Timeline (Redacted — no API keys, prompts, URLs, or listener text)")
        appendLine(
            "Summary: ready=${stats.ready}/${stats.eligible} aired=${stats.airedTotal}/${stats.totalCompletedAutomatic} " +
                "original=${stats.original} fallback=${stats.fallback} cancelled=${stats.cancelled} failed=${stats.failed} unknown=${stats.unknown}",
        )
        if (queueDrops.isNotEmpty()) appendLine("Telemetry drops: $queueDrops")
        appendLine("--- Recent Decisions (${decisions.size}) ---")
        decisions.take(25).forEach { d ->
            appendLine("${d.createdAtEpochMs} | ${d.breakId ?: "pre"} | ${d.source} | ${d.outputState} | ${d.outcome} | ${d.reason}")
        }
    }

/** FIX-14: Uses the exact same AppContainer.currentReadiness() evaluation as /healthz & webhook. */
@Composable
internal fun ReadinessAndPcmCards(
    graph: com.cavefm.di.AppContainer,
    state: com.cavefm.ui.viewmodel.StationUiState,
    telemetry: com.cavefm.domain.model.TelemetrySnapshot,
    problemNow: com.cavefm.music.SourceProblem?,
    now: Long,
) {
    CaveCard {
        Text(stationCopy("Ετοιμότητα", "Readiness"), fontWeight = FontWeight.Bold)
        val aiReady = graph.router.available()
        val readiness =
            remember(state.phase, state.currentTrack?.isPlaying, state.outputLost, problemNow, now) {
                graph.currentReadiness()
            }
        listOf(
            stationCopy("Υπηρεσία", "Service") to readiness.serviceLive,
            "Bluetooth A2DP" to (!state.outputLost && telemetry.device.btSpeakerName != null),
            stationCopy("Πηγή", "Source") + " · ${readiness.sourceType.name}" to readiness.sourceReady,
            stationCopy("Επιβεβαιωμένη αναπαραγωγή", "Playback confirmed") to readiness.playbackConfirmed,
            stationCopy("Πάροχοι AI", "AI pool") to aiReady,
        ).forEach { (label, ok) ->
            KeyValue(
                label,
                if (ok) stationCopy("● Έτοιμο", "● Ready") else stationCopy("○ Έλεγχος", "○ Check"),
                if (ok) MonitoringEmerald else ArmedAmber,
            )
        }
        KeyValue(stationCopy("Κατάσταση", "Status"), readiness.status.name, if (readiness.healthy) MonitoringEmerald else ArmedAmber)
        readiness.cause?.let { KeyValue(stationCopy("Αιτία", "Cause"), it, ArmedAmber) }
    }
    CaveCard {
        Text(stationCopy("Τελευταία φωνή · PCM", "Last voice · PCM"), color = TextMuted)
        KeyValue("Peak · 4×", telemetry.peakDb?.let { "%.1f dBTP".format(it) } ?: "—")
        KeyValue("Integrated", telemetry.lufs?.let { "%.1f LUFS".format(it) } ?: "—")
        KeyValue("AudioTrack underruns", telemetry.underruns?.toString() ?: "—")
    }
}
