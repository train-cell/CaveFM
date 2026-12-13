package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.RequestEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

data class ModelScore(
    val keyId: String,
    val model: String,
    val ewmaMs: Long,
    val p50Ms: Long,
    val samples: Int,
    val successPct: Int,
    val consecutiveFailures: Int,
)

/**
 * Adaptive EWMA Model Scoreboard (`TEL-03`): tracks rolling 20 outcomes + EWMA
 * latency per `(keyId, model)` and promotes faster healthy models without ever
 * bypassing cooldowns or explicit exclusions.
 */
class EwmaModelScoreboard(
    private val alpha: Double = 0.30,
) {
    private class Entry {
        var ewma: Double = 0.0
        var initialized = false
        val latencies = ArrayDeque<Long>(20)
        val outcomes = ArrayDeque<Boolean>(20)
        var consecutiveFailures = 0
    }

    private val lock = Any()
    private val entries = mutableMapOf<Pair<String, String>, Entry>()

    fun record(
        keyId: String,
        model: String,
        latencyMs: Long,
        success: Boolean,
    ) = synchronized(lock) {
        val e = entries.getOrPut(keyId to model) { Entry() }
        val ms = latencyMs.coerceAtLeast(1L).toDouble()
        e.ewma = if (!e.initialized) ms else alpha * ms + (1.0 - alpha) * e.ewma
        e.initialized = true
        if (e.latencies.size == 20) e.latencies.removeFirst()
        e.latencies.addLast(latencyMs.coerceAtLeast(0L))
        if (e.outcomes.size == 20) e.outcomes.removeFirst()
        e.outcomes.addLast(success)
        e.consecutiveFailures = if (success) 0 else e.consecutiveFailures + 1
    }

    fun scores(): List<ModelScore> =
        synchronized(lock) {
            entries.entries.map { (pair, e) ->
                val sorted = e.latencies.sorted()
                val p50 = sorted.getOrNull(sorted.size / 2) ?: 0L
                val ok = e.outcomes.count { it }
                val pct = if (e.outcomes.isEmpty()) 0 else (ok * 100) / e.outcomes.size
                ModelScore(pair.first, pair.second, e.ewma.toLong(), p50, e.outcomes.size, pct, e.consecutiveFailures)
            }
        }

    fun rankModels(
        configured: List<String>,
        excluded: Set<String>,
    ): List<String> =
        synchronized(lock) {
            val candidates = configured.filterNot { it in excluded }
            candidates.sortedWith(
                compareBy<String> { model ->
                    val stats = entries.filterKeys { it.second == model }.values
                    val maxFail = stats.maxOfOrNull { it.consecutiveFailures } ?: 0
                    if (maxFail >= 3) 1 else 0
                }.thenBy { model ->
                    val stats = entries.filterKeys { it.second == model }.values.filter { it.initialized }
                    stats.minOfOrNull { it.ewma } ?: Double.MAX_VALUE
                },
            )
        }
}

@Serializable
data class StructuredLogEntry(
    val ts: Long,
    val lvl: String,
    val mod: String,
    val breakId: String? = null,
    val msg: String,
)

/**
 * Structured JSONL Ring + Rotating File Logger (`TEL-04`): allowlisted fields,
 * strict secret + email + query redaction, single valid JSON object per line,
 * plus module & severity filtering.
 */
class StructuredJsonlLogger(
    private val redactor: SecretRedactor,
    private val file: File? = null,
    private val maxRing: Int = 300,
    private val maxFileBytes: Long = 250_000L,
) {
    private val json = Json { encodeDefaults = false }
    private val emailPattern = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val queryPattern = Regex("(query|q)=[^&\\s]+", RegexOption.IGNORE_CASE)
    private val lock = Any()
    private val ring = ArrayDeque<StructuredLogEntry>(maxRing)

    fun log(
        level: String,
        module: String,
        breakId: String? = null,
        message: String,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val scrubbed =
            queryPattern
                .replace(emailPattern.replace(redactor.redact(message), "[email]"), "$1=[redacted]")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .take(400)
        val entry = StructuredLogEntry(timestampMs, level.uppercase().take(1), module.take(24), breakId?.take(24), scrubbed)
        val line = json.encodeToString(StructuredLogEntry.serializer(), entry)
        synchronized(lock) {
            if (ring.size >= maxRing) ring.removeFirst()
            ring.addLast(entry)
            file?.let { f ->
                runCatching {
                    f.parentFile?.mkdirs()
                    if (f.exists() && f.length() > maxFileBytes) f.writeText("")
                    f.appendText("$line\n")
                }
            }
        }
    }

    fun filter(
        module: String? = null,
        minLevel: String = "D",
        search: String = "",
    ): List<StructuredLogEntry> =
        synchronized(lock) {
            val minRank = levelRank(minLevel)
            val q = search.trim()
            ring.filter { e ->
                levelRank(e.lvl) >= minRank &&
                    (module.isNullOrBlank() || e.mod.equals(module, ignoreCase = true)) &&
                    (q.isBlank() || e.msg.contains(q, ignoreCase = true) || e.breakId?.contains(q, ignoreCase = true) == true)
            }
        }

    private fun levelRank(lvl: String): Int =
        when (lvl.uppercase().take(1)) {
            "E" -> 3
            "W" -> 2
            "I" -> 1
            else -> 0
        }
}

data class QuotaBurnRateSummary(
    val requestsLastHour: Int,
    val requestsLast24h: Int,
    val rateLimited24h: Int,
    val dailyLimit: Int?,
    val estimatedHoursRemaining: Double?,
)

/** Per-key/station 1h & 24h burn-rate estimator (`TEL-08`). */
object QuotaBurnRateEstimator {
    fun estimate(
        events: List<RequestEvent>,
        nowMs: Long,
        dailyLimit: Int?,
    ): QuotaBurnRateSummary {
        val lastHour = events.count { it.timeMs in (nowMs - 3600_000L)..nowMs }
        val last24 = events.filter { it.timeMs in (nowMs - 86_400_000L)..nowMs }
        val r429 = last24.count { "429" in it.outcome }
        val remHours =
            if (dailyLimit != null && dailyLimit > 0 && lastHour > 0) {
                ((dailyLimit - last24.size).coerceAtLeast(0)).toDouble() / lastHour.toDouble()
            } else {
                null
            }
        return QuotaBurnRateSummary(lastHour, last24.size, r429, dailyLimit, remHours)
    }
}

/** Bounded failure root-cause taxonomy (`TEL-10`) preventing high-cardinality error labels. */
enum class FailureCause {
    LLM_TIMEOUT,
    TTS_TIMEOUT,
    ALL_PROVIDERS_EXHAUSTED,
    USER_SKIPPED_TRACK,
    NETWORK_OFFLINE,
    OUTPUT_ERROR,
    NO_ASSET,
    UNKNOWN,
}

object FailureTaxonomy {
    fun classify(rawReason: String?): FailureCause {
        val low = rawReason?.lowercase().orEmpty()
        return when {
            "llm" in low && "timeout" in low -> FailureCause.LLM_TIMEOUT
            "tts" in low && "timeout" in low -> FailureCause.TTS_TIMEOUT
            "exhaust" in low || "429" in low -> FailureCause.ALL_PROVIDERS_EXHAUSTED
            "skip" in low -> FailureCause.USER_SKIPPED_TRACK
            "dns" in low || "host" in low || "offline" in low || "network" in low -> FailureCause.NETWORK_OFFLINE
            "output" in low || "route" in low || "bt" in low -> FailureCause.OUTPUT_ERROR
            "no_asset" in low || "missing" in low -> FailureCause.NO_ASSET
            else -> FailureCause.UNKNOWN
        }
    }
}
