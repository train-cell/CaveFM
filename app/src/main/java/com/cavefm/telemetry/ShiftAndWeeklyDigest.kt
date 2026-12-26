package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.db.TelemetrySampleEntity
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.radio.MusicSourceType

data class ShiftReport(
    val scheduledBreaks: Int,
    val originalAired: Int,
    val fallbackAired: Int,
    val missedBreaks: Int,
    /** FIX-13: user/action cancellations, separate from technical failures. */
    val cancelledBreaks: Int,
    val maxLatencyMs: Long?,
    val gapMinutes: Long,
    val fallbackPrepared: Int = fallbackAired,
    val fallbackCancelled: Int = 0,
)

data class WeeklyWrapped(
    val serviceHours: Float,
    val totalVoiceSeconds: Float,
    val totalBreaks: Int,
    val topDj: String,
    val fastestModel: String,
    val avgTempC: Float?,
    val topArtists: List<String>,
    /** FIX-20: explicit count and duration of sampling gaps so observed hours are honest. */
    val gapCount: Int = 0,
    val gapMinutes: Long = 0L,
)

/** Gap-aware overnight shift report (`A20`, FIX-13) and local weekly digest (`TEL-12`, FIX-20). */
object ShiftAndWeeklyDigest {
    private const val MAX_CONTIGUOUS_STEP_MS = 30 * 60_000L

    fun shiftReport(
        events: List<BreakEvent>,
        samples: List<TelemetrySampleEntity>,
        fromMs: Long,
        toMs: Long,
    ): ShiftReport {
        val window = events.filter { it.automatic && it.startedMs in fromMs..toMs }
        val metrics = DeliveryMetrics.from(window)
        val maxLat = window.mapNotNull { e -> e.readyMs?.minus(e.startedMs)?.takeIf { it >= 0 } }.maxOrNull()
        val sortedSamples = samples.filter { it.sampledAtEpochMs in fromMs..toMs }.sortedBy { it.sampledAtEpochMs }
        var gapMs = 0L
        for (i in 1 until sortedSamples.size) {
            val dt = sortedSamples[i].sampledAtEpochMs - sortedSamples[i - 1].sampledAtEpochMs
            if (dt > MAX_CONTIGUOUS_STEP_MS) gapMs += dt
        }
        return ShiftReport(
            scheduledBreaks = window.size,
            originalAired = metrics.original,
            fallbackAired = metrics.fallback,
            missedBreaks = metrics.failed,
            cancelledBreaks = metrics.cancelled,
            maxLatencyMs = maxLat,
            gapMinutes = gapMs / 60_000L,
            fallbackPrepared = metrics.fallbackPrepared,
            fallbackCancelled = metrics.fallbackCancelled,
        )
    }

    fun weeklyWrapped(
        logs: List<BroadcastLogEntity>,
        samples: List<TelemetrySampleEntity>,
    ): WeeklyWrapped {
        val times = samples.map { it.sampledAtEpochMs }.sorted()
        var activeMs = 0L
        var gapCount = 0
        var gapMs = 0L
        for (i in 1 until times.size) {
            val dt = times[i] - times[i - 1]
            when {
                dt < 0L -> Unit
                dt <= MAX_CONTIGUOUS_STEP_MS -> activeMs += dt
                else -> {
                    gapCount++
                    gapMs += dt
                }
            }
        }
        val serviceHours = activeMs / 3_600_000f
        val voiceSec = logs.sumOf { it.durationSec.toDouble() }.toFloat()
        val topDj =
            logs
                .groupingBy { it.personaName }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: "—"
        val fastest =
            logs
                .filter { it.llmMs > 0 && it.llmModel != "prebuilt" && it.llmModel != "offline" }
                .groupBy { it.llmModel }
                .mapValues { (_, list) -> list.map { it.llmMs }.average() }
                .minByOrNull { it.value }
                ?.key ?: "—"
        val validTemps = samples.map { it.batteryTempC }.filter { it > 0f }
        val avgTemp = if (validTemps.isEmpty()) null else validTemps.average().toFloat()
        val artists =
            logs
                .mapNotNull {
                    it.prevTrack
                        ?.substringAfter(" — ", "")
                        ?.trim()
                        ?.takeIf { a -> a.isNotBlank() }
                }.groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(5)
                .map { it.key }
        return WeeklyWrapped(serviceHours, voiceSec, logs.size, topDj, fastest, avgTemp, artists, gapCount, gapMs / 60_000L)
    }
}

data class IssueDiagnosticsBundle(
    val previewText: String,
    val logLinesIncluded: Int,
)

/** Allowlisted issue diagnostics export with preview & zero PII/coordinates/tokens (`A27`). */
object IssueDiagnosticsBuilder {
    private val emailRegex = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val queryRegex = Regex("(query|q|ticket|token|key)=[^&\\s]+", RegexOption.IGNORE_CASE)
    private val urlRegex = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)

    fun build(
        appVersion: String,
        sourceType: MusicSourceType,
        snapshot: TelemetrySnapshot,
        settings: StationSettings,
        recentLogs: List<String> = emptyList(),
        includeLogs: Boolean = false,
        redactor: SecretRedactor = SecretRedactor(),
    ): IssueDiagnosticsBundle {
        val scrubbedLogs =
            if (includeLogs) {
                recentLogs.takeLast(40).map { line ->
                    var s = redactor.redact(line)
                    s = urlRegex.replace(s, "[url]")
                    s = emailRegex.replace(s, "[email]")
                    queryRegex.replace(s, "$1=[redacted]")
                }
            } else {
                emptyList()
            }
        val text =
            buildString {
                appendLine("CaveFM Diagnostics (allowlisted, zero PII/secrets/coordinates)")
                appendLine("version=$appVersion source=${sourceType.name} lang=${settings.language.name} tz=${settings.timezone}")
                appendLine(
                    "hits=${snapshot.pregenHits} missed=${snapshot.pregenMissedDeadlines} " +
                        "fallbacks_aired=${snapshot.offlineFallbacksAired} fallbacks_prepared=${snapshot.offlineFallbacks} " +
                        "fallbacks_cancelled=${snapshot.offlineFallbacksCancelled}",
                )
                appendLine("llm_p95=${snapshot.llm.p95}ms tts_p95=${snapshot.tts.p95}ms dsp_p95=${snapshot.dsp.p95}ms")
                appendLine(
                    "temp=${snapshot.device.batteryTempC}C disk=${snapshot.device.diskFreeMb}MB " +
                        "rss=${snapshot.device.memoryRssMb}MB heap=${snapshot.device.heapMb}MB " +
                        "process_uptime=${snapshot.device.uptimeSec}s broadcast=${snapshot.broadcastUptimeSec}s",
                )
                if (snapshot.queueDrops.isNotEmpty()) {
                    appendLine("queue_drops=${snapshot.queueDrops}")
                }
                if (scrubbedLogs.isNotEmpty()) {
                    appendLine("--- redacted_logs (${scrubbedLogs.size}) ---")
                    scrubbedLogs.forEach { appendLine(it) }
                }
            }
        return IssueDiagnosticsBundle(previewText = redactor.redact(text), logLinesIncluded = scrubbedLogs.size)
    }
}
