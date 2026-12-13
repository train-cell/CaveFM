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
    val maxLatencyMs: Long?,
    val gapMinutes: Long,
)

data class WeeklyWrapped(
    val serviceHours: Float,
    val totalVoiceSeconds: Float,
    val totalBreaks: Int,
    val topDj: String,
    val fastestModel: String,
    val avgTempC: Float?,
    val topArtists: List<String>,
)

/** Gap-aware overnight shift report (`A20`) and local weekly digest (`TEL-12`). */
object ShiftAndWeeklyDigest {
    fun shiftReport(
        events: List<BreakEvent>,
        samples: List<TelemetrySampleEntity>,
        fromMs: Long,
        toMs: Long,
    ): ShiftReport {
        val window = events.filter { it.automatic && it.startedMs in fromMs..toMs }
        val original = window.count { it.status == "aired" && it.source != "fallback" }
        val fallback = window.count { it.status == "aired" && it.source == "fallback" }
        val missed = window.count { it.status !in setOf("planned", "armed", "playing", "aired") }
        val maxLat = window.mapNotNull { e -> e.readyMs?.minus(e.startedMs)?.takeIf { it >= 0 } }.maxOrNull()
        val sortedSamples = samples.filter { it.sampledAtEpochMs in fromMs..toMs }.sortedBy { it.sampledAtEpochMs }
        var gapMs = 0L
        for (i in 1 until sortedSamples.size) {
            val dt = sortedSamples[i].sampledAtEpochMs - sortedSamples[i - 1].sampledAtEpochMs
            if (dt > 30 * 60_000L) gapMs += dt
        }
        return ShiftReport(window.size, original, fallback, missed, maxLat, gapMs / 60_000L)
    }

    fun weeklyWrapped(
        logs: List<BroadcastLogEntity>,
        samples: List<TelemetrySampleEntity>,
    ): WeeklyWrapped {
        val serviceHours =
            samples.map { it.sampledAtEpochMs }.sorted().zipWithNext().sumOf { (a, b) ->
                (b - a).takeIf { it <= 30 * 60000L } ?: 0L
            } / 3600000f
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
        return WeeklyWrapped(serviceHours, voiceSec, logs.size, topDj, fastest, avgTemp, artists)
    }
}

data class IssueDiagnosticsBundle(
    val previewText: String,
    val logLinesIncluded: Int,
)

/** Allowlisted issue diagnostics export with preview & zero PII/coordinates/tokens (`A27`). */
object IssueDiagnosticsBuilder {
    private val emailRegex = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val queryRegex = Regex("(query|q)=[^&\\s]+", RegexOption.IGNORE_CASE)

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
                    queryRegex.replace(emailRegex.replace(redactor.redact(line), "[email]"), "$1=[redacted]")
                }
            } else {
                emptyList()
            }
        val text =
            buildString {
                appendLine("CaveFM Diagnostics (allowlisted, zero PII/secrets/coordinates)")
                appendLine("version=$appVersion source=${sourceType.name} lang=${settings.language.name} tz=${settings.timezone}")
                appendLine("hits=${snapshot.pregenHits} missed=${snapshot.pregenMissedDeadlines} fallbacks=${snapshot.offlineFallbacks}")
                appendLine("llm_p95=${snapshot.llm.p95}ms tts_p95=${snapshot.tts.p95}ms dsp_p95=${snapshot.dsp.p95}ms")
                appendLine(
                    "temp=${snapshot.device.batteryTempC}C disk=${snapshot.device.diskFreeMb}MB uptime=${snapshot.device.uptimeSec}s",
                )
                if (scrubbedLogs.isNotEmpty()) {
                    appendLine("--- redacted_logs (${scrubbedLogs.size}) ---")
                    scrubbedLogs.forEach { appendLine(it) }
                }
            }
        return IssueDiagnosticsBundle(previewText = redactor.redact(text), logLinesIncluded = scrubbedLogs.size)
    }
}
