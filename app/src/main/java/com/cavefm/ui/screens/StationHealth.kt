package com.cavefm.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.TelemetrySampleEntity
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.components.MetricTile
import com.cavefm.ui.components.SparklineCanvas
import com.cavefm.ui.mode
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable internal fun StationHealth(
    graph: AppContainer,
    state: StationUiState,
) {
    val telemetry by graph.telemetry.snapshot.collectAsStateWithLifecycle()
    val connected by graph.spotifyAuth.connected.collectAsStateWithLifecycle()
    val ledger = graph.db.ledger()
    var now by remember { mutableLongStateOf(graph.clock.epochMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60000)
            now = graph.clock.epochMillis()
        }
    }
    val since = now - 7 * 86400000L
    val events by remember(since) { ledger.events(since) }.collectAsStateWithLifecycle(emptyList())
    val samples by remember(since) { ledger.samples(since) }.collectAsStateWithLifecycle(emptyList())
    val decisions by graph.db
        .breakDecisionDao()
        .recent(40)
        .collectAsStateWithLifecycle(emptyList())
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val settings by graph.settingsRepo.settings.collectAsStateWithLifecycle()
    val time = stationTime(settings.timezone)
    StageHeader(
        settings,
        state,
        time.format(
            java.time.format.DateTimeFormatter
                .ofPattern("HH:mm  z", java.util.Locale.ENGLISH),
        ),
    )
    HealthSummary(now, events, samples, telemetry, state)
    // NEW-20: concrete timeline explanation + symbolic replay + safe redacted export + clear.
    WhyNotAiredCard(
        events = events,
        decisions = decisions,
        queueDrops = telemetry.queueDrops,
        timezone = settings.timezone,
        onClearTimeline = { scope.launch { graph.db.breakDecisionDao().clear() } },
    )
    val aired by remember(since) { ledger.aired(since) }.collectAsStateWithLifecycle(emptyList())
    val usage by remember(now) { ledger.usage(now - 86400000L) }.collectAsStateWithLifecycle(emptyList())
    val wrapped =
        remember(aired, samples) {
            com.cavefm.telemetry.ShiftAndWeeklyDigest
                .weeklyWrapped(aired, samples)
        }
    val shift =
        remember(events, samples, now) {
            com.cavefm.telemetry.ShiftAndWeeklyDigest
                .shiftReport(events, samples, now - 8 * 3600000L, now)
        }
    CaveCard {
        Text("Shift · last 8 hours", fontWeight = FontWeight.Bold)
        KeyValue("Scheduled · original · fallback", "${shift.scheduledBreaks} · ${shift.originalAired} · ${shift.fallbackAired}")
        KeyValue("Missed · peak latency", "${shift.missedBreaks} · " + (shift.maxLatencyMs?.let { "$it ms" } ?: "—"))
        KeyValue("Cancelled (user/action)", "${shift.cancelledBreaks}")
        KeyValue("Internal sampling gaps", if (samples.size < 2)"—" else "${shift.gapMinutes} min")
    }
    WeeklyWrappedCard(wrapped)
    CaveCard {
        Text("Provider usage · rolling 24h", fontWeight = FontWeight.Bold)
        var limit by rememberSaveable { mutableStateOf("") }
        androidx.compose.material3.OutlinedTextField(
            limit,
            { limit = it.filter { c -> c.isDigit() }.take(8) },
            label = { Text("Optional daily requests per key") },
            singleLine = true,
        )
        val groups = remember(usage) { usage.groupBy { it.keyId } }
        if (groups.isEmpty())Text("No requests recorded", color = TextMuted)
        for ((key, rows) in groups) {
            val burn =
                com.cavefm.telemetry.QuotaBurnRateEstimator
                    .estimate(rows, now, limit.toIntOrNull())
            KeyValue("$key · 1h / 24h / 429", "${burn.requestsLastHour} / ${burn.requestsLast24h} / ${burn.rateLimited24h}")
            burn.estimatedHoursRemaining?.let { KeyValue("Estimate at last hour’s rate", "%.1f h".format(it)) }
        }
        val scores = graph.storage.scoreboard.scores()
        for (score in scores.sortedBy { it.ewmaMs }.take(10)) {
            KeyValue("${score.keyId} · ${score.model}", "${score.ewmaMs}ms · ${score.successPct}%")
        }
    }
    val problemNow by graph.radio.transport.problemState
        .collectAsStateWithLifecycle()
    ReadinessAndPcmCards(graph, state, telemetry, problemNow, now)
}

@Composable internal fun HealthSummary(
    now: Long,
    events: List<BreakEvent>,
    samples: List<TelemetrySampleEntity>,
    telemetry: TelemetrySnapshot,
    station: StationUiState? = null,
) {
    var hours by rememberSaveable { mutableIntStateOf(1) }
    val recent = remember(events, now, hours) { events.filter { it.startedMs >= now - hours * 3600000L } }
    val stats = remember(recent) { DeliveryMetrics.from(recent) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1, 24, 168).forEach { h -> CaveChip(if (h == 168)"7d" else "${h}h", hours == h) { hours = h } }
    }
    Text(
        when (hours) {
            1 -> stationCopy("Τελευταία ώρα", "Last hour")
            24 -> stationCopy("Τελευταίο 24ωρο", "Last 24 hours")
            else -> stationCopy("Τελευταίες 7 ημέρες", "Last 7 days")
        },
        fontSize = 26.sp,
        fontWeight = FontWeight.Bold,
    )
    MetricTile(
        stationCopy("Έτοιμα πριν την αλλαγή", "Ready before transition"),
        if (stats.eligible ==
            0
        ) {
            "—"
        } else {
            "${stats.ready} / ${stats.eligible}"
        },
    )
    if (stats.durations.isNotEmpty()) {
        val values = stats.durations.take(12).reversed()
        Canvas(
            Modifier.fillMaxWidth().height(80.dp).semantics {
                contentDescription = "Recent production times in milliseconds " + values.joinToString()
            },
        ) {
            val w = size.width / 12
            val max = values.max().coerceAtLeast(12000)
            values.forEachIndexed { i, v ->
                val h = size.height * v / max
                drawRoundRect(if (v > 12000)ArmedAmber else GlacialCyan, Offset(i * w, size.height - h), Size(w * .8f, h), CornerRadius(3f))
            }
        }
    }
    Text(
        stationCopy("Χρόνοι παραγωγής · n = ", "Production · n = ") + stats.durations.size + "    /    p95 " + (
            stats.totalP95?.let {
                "$it ms"
            } ?: "—"
        ),
        style = MaterialTheme.typography.labelMedium,
    )
    val last = recent.firstOrNull()
    var detail by remember { mutableStateOf(false) }
    val speaking = station?.speaking
    val error = station?.lastFailure ?: last?.reason
    val title =
        when {
            station?.outputLost == true -> stationCopy("Διακοπή εξόδου", "Output disconnected")
            speaking?.segmentType == com.cavefm.domain.model.SegmentType.OFFLINE_FALLBACK ->
                stationCopy(
                    "Παίζει τοπικό εφεδρικό",
                    "Local fallback on air",
                )
            speaking != null -> stationCopy("Ανοιχτό μικρόφωνο", "Voice on air")
            error != null -> error.replace('_', ' ')
            else -> stationCopy("Αυτόματα διαλείμματα", "Automatic breaks")
        }

    fun ms(n: Long?) = n?.takeIf { it > 0 }?.let { "$it ms" } ?: "—"
    val info =
        when {
            station?.outputLost == true ->
                stationCopy(
                    "Νέα cues σε παύση · Έλεγξε το ηχείο στο On Air",
                    "Cues paused · Check speaker in On Air",
                )
            last?.source == "fallback" ->
                (
                    error?.replace(
                        '_',
                        ' ',
                    ) ?: stationCopy("Αστοχία παραγωγής", "Render failed")
                ) + " → " + last.breakId + " → WAV"
            speaking != null -> stationCopy("Η αναπαραγωγή δεν έχει τελειώσει", "Playback in progress")
            else ->
                "LLM " + ms(last?.llmMs ?: telemetry.llm.last) + "   TTS " + ms(last?.ttsMs ?: telemetry.tts.last) + "   DSP " +
                    ms(last?.dspMs ?: telemetry.dsp.last)
        }
    CueStrip(
        title,
        info,
        if (station != null &&
            (station.outputLost || speaking != null)
        ) {
            station.mode().tint
        } else if (error == null) {
            MonitoringEmerald
        } else {
            ArmedAmber
        },
    ) { detail = !detail }
    if (detail) {
        recent.take(12).forEach {
            Text(
                it.breakId + "  /  " + it.segment + " → " + it.status + " · " + (it.source ?: "—"),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    CaveCard {
        KeyValue(
            stationCopy("Παίχτηκαν · σύνολο", "Aired · completed"),
            if (stats.totalCompletedAutomatic == 0) "—" else "${stats.airedTotal} / ${stats.totalCompletedAutomatic}",
        )
        KeyValue(stationCopy("Πρωτότυπα · στον αέρα", "Original · completed"), stats.original.toString())
        KeyValue(
            stationCopy("Εφεδρικά (έτοιμα / στον αέρα / ακυρ.)", "Fallback (prep / aired / canc.)"),
            "${stats.fallbackPrepared} / ${stats.fallback} / ${stats.fallbackCancelled}",
        )
        KeyValue(stationCopy("Ακυρώσεις (χειρισμός/ουρά)", "Cancelled (action/queue)"), stats.cancelled.toString())
        KeyValue(stationCopy("Αστοχίες", "Failed"), stats.failed.toString())
        KeyValue(stationCopy("Εκκρεμή / άγνωστα", "Pending / unknown"), stats.unknown.toString())
        KeyValue("Margin · p10", stats.marginP10?.let { "$it ms" } ?: "—")
    }
    val window = samples.filter { it.sampledAtEpochMs >= now - maxOf(24, hours) * 3600000L }
    CaveCard {
        Text(if (hours == 168)"7 days" else "24 hours", fontWeight = FontWeight.Bold)
        listOf(
            Triple("Battery °C", 42f, window.map { it.sampledAtEpochMs to it.batteryTempC }.filter { it.second >= 0 }),
            Triple("Charge %", 80f, window.map { it.sampledAtEpochMs to it.batteryPct.toFloat() }.filter { it.second >= 0 }),
            Triple("Production p95 · s", 12f, window.map { it.sampledAtEpochMs to it.pregenP95Ms / 1000f }.filter { it.second > 0 }),
        ).forEach { (label, threshold, points) ->
            KeyValue(label, points.lastOrNull()?.second?.let { "%.1f".format(it) } ?: "—")
            if (points.isNotEmpty())SparklineCanvas(points, threshold, "$label · threshold $threshold · " + points.size + " samples")
        }
    }
}
