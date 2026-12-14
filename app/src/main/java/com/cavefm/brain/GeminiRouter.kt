package com.cavefm.brain

import com.cavefm.core.TimeProvider
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** An opaque BYOK key slot; the raw key never enters metrics, DB, UI or logs. */
data class KeySlot(
    val keyId: String,
    val apiKey: String,
)

/** Outcome of a router selection attempt. */
data class RouterSelection(
    val key: KeySlot,
    val model: String,
)

class AllProvidersExhaustedException(
    val attempts: Int,
) : RuntimeException("All Gemini providers exhausted after $attempts attempts")

/**
 * BYOK key pool + model fallback cascade with a per-(key, model) cooldown
 * matrix and DST-safe America/Los_Angeles midnight reset for daily quotas.
 *
 * Selection is model-first round-robin: the highest-priority model is kept
 * hot for voice/script quality, and only when every key for that model is
 * cooled/quarantined does the cascade drop to the next model.
 */
class GeminiRouter(
    private val keys: List<KeySlot>,
    private val llmModels: List<String>,
    private val ttsModels: List<String>,
    private val clock: TimeProvider,
    private val pacificZone: ZoneId = PACIFIC,
) {
    private val lock = Any()
    private val pairCooldown = mutableMapOf<Pair<String, String>, Long>()
    private val keyQuarantine = mutableMapOf<String, Long>()
    private val modelDisabledUntil = mutableMapOf<String, Long>()
    private val rrCursor = mutableMapOf<String, Int>()
    private val pairMetrics = mutableMapOf<Pair<String, String>, PairMetrics>()

    private class PairMetrics(
        var successCount: Int = 0,
        var error429Rpm: Int = 0,
        var error429Rpd: Int = 0,
        var errorOther: Int = 0,
        var lastUsedEpochMs: Long = 0,
    )

    private fun metricsFor(
        keyId: String,
        model: String,
    ) = pairMetrics.getOrPut(keyId to model) { PairMetrics() }

    val alerts: MutableList<StationAlertEvent> = CopyOnWriteArrayList()

    fun selectLlm(
        excludeModels: Set<String> = emptySet(),
        excludePairs: Set<Pair<String, String>> = emptySet(),
    ): RouterSelection = select(llmModels, excludeModels, excludePairs)

    fun selectTts(
        excludeModels: Set<String> = emptySet(),
        excludePairs: Set<Pair<String, String>> = emptySet(),
    ): RouterSelection = select(ttsModels, excludeModels, excludePairs)

    private fun select(
        models: List<String>,
        excludeModels: Set<String>,
        excludePairs: Set<Pair<String, String>>,
    ): RouterSelection =
        synchronized(lock) {
            val now = clock.epochMillis()
            var attempts = 0
            for (model in models) {
                if (model in excludeModels) continue
                if ((modelDisabledUntil[model] ?: 0L) > now) continue
                val available = keys.filter { isKeyUsable(it, model, now) && (it.keyId to model) !in excludePairs }
                if (available.isEmpty()) continue
                attempts += available.size
                val cursor = rrCursor.getOrDefault(model, 0)
                val key = available[cursor % available.size]
                rrCursor[model] = cursor + 1
                return RouterSelection(key, model)
            }
            throw AllProvidersExhaustedException(attempts)
        }

    private fun isKeyUsable(
        key: KeySlot,
        model: String,
        now: Long,
    ): Boolean = (keyQuarantine[key.keyId] ?: 0L) <= now && (pairCooldown[key.keyId to model] ?: 0L) <= now

    fun recordSuccess(
        keyId: String,
        model: String,
    ) = synchronized(lock) {
        pairCooldown.remove(keyId to model)
        val m = metricsFor(keyId, model)
        m.successCount++
        m.lastUsedEpochMs = clock.epochMillis()
    }

    /**
     * Deterministic HTTP error classification. Returns the cooldown applied
     * (or disable/quarantine window).
     */
    fun recordError(
        keyId: String,
        model: String,
        httpCode: Int,
        body: String,
    ): Long =
        synchronized(lock) {
            val now = clock.epochMillis()
            val m = metricsFor(keyId, model)
            m.lastUsedEpochMs = now
            when {
                httpCode == 429 && isDailyQuota(body) -> {
                    m.error429Rpd++
                    val until = nextPacificMidnightPlus5(now)
                    pairCooldown[keyId to model] = until
                    until - now
                }
                httpCode == 429 -> {
                    m.error429Rpm++
                    pairCooldown[keyId to model] = now + RPM_COOLDOWN_MS
                    RPM_COOLDOWN_MS
                }
                httpCode in SERVER_CODES -> {
                    m.errorOther++
                    pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
                    SERVER_COOLDOWN_MS
                }
                (httpCode == 404 || httpCode == 400) && isModelMissing(body) -> {
                    m.errorOther++
                    modelDisabledUntil[model] = now + MODEL_DISABLE_MS
                    MODEL_DISABLE_MS
                }
                httpCode == 401 || httpCode == 403 -> {
                    m.errorOther++
                    keyQuarantine[keyId] = now + KEY_QUARANTINE_MS
                    alerts.add(StationAlertEvent.KeyInvalid(keyId))
                    KEY_QUARANTINE_MS
                }
                else -> {
                    m.errorOther++
                    pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
                    SERVER_COOLDOWN_MS
                }
            }
        }

    fun recordIoError(
        keyId: String,
        model: String,
    ): Long =
        synchronized(lock) {
            val now = clock.epochMillis()
            val m = metricsFor(keyId, model)
            m.errorOther++
            m.lastUsedEpochMs = now
            pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
            SERVER_COOLDOWN_MS
        }

    /** Opaque (keyId, model) health matrix for telemetry; never contains raw keys. */
    fun metrics(): List<com.cavefm.domain.model.KeyModelMetrics> =
        synchronized(lock) {
            pairMetrics.entries.map { entry ->
                val keyId = entry.key.first
                val modelName = entry.key.second
                val m = entry.value
                val effectiveCooldown =
                    maxOf(
                        pairCooldown[entry.key] ?: 0L,
                        keyQuarantine[keyId] ?: 0L,
                        modelDisabledUntil[modelName] ?: 0L,
                    )
                com.cavefm.domain.model.KeyModelMetrics(
                    keyId = keyId,
                    modelName = modelName,
                    successCount = m.successCount,
                    error429Rpm = m.error429Rpm,
                    error429Rpd = m.error429Rpd,
                    errorOther = m.errorOther,
                    lastUsedEpochMs = m.lastUsedEpochMs,
                    cooldownUntilEpochMs = effectiveCooldown,
                )
            }
        }

    fun cooldownRemaining(
        keyId: String,
        model: String,
        now: Long = clock.epochMillis(),
    ): Long = synchronized(lock) { ((pairCooldown[keyId to model] ?: 0L) - now).coerceAtLeast(0L) }

    fun isModelDisabled(
        model: String,
        now: Long = clock.epochMillis(),
    ): Boolean = synchronized(lock) { (modelDisabledUntil[model] ?: 0L) > now }

    fun isKeyQuarantined(
        keyId: String,
        now: Long = clock.epochMillis(),
    ): Boolean = synchronized(lock) { (keyQuarantine[keyId] ?: 0L) > now }

    /** Next 00:05 America/Los_Angeles strictly after [nowEpochMs], DST-safe. */
    private fun nextPacificMidnightPlus5(nowEpochMs: Long): Long {
        val zoned: ZonedDateTime = Instant.ofEpochMilli(nowEpochMs).atZone(pacificZone)
        val today0005 = zoned.toLocalDate().atTime(0, 5).atZone(pacificZone)
        return if (today0005.toInstant().toEpochMilli() > nowEpochMs) {
            today0005.toInstant().toEpochMilli()
        } else {
            today0005.plusDays(1).toInstant().toEpochMilli()
        }
    }

    private fun isDailyQuota(body: String): Boolean {
        val lower = body.lowercase()
        return "perday" in lower || "daily" in lower || "generaterequestsperday" in lower
    }

    private fun isModelMissing(body: String): Boolean {
        val lower = body.lowercase()
        return "not found" in lower || "not supported" in lower
    }

    sealed interface StationAlertEvent {
        data class KeyInvalid(
            val keyId: String,
        ) : StationAlertEvent
    }

    companion object {
        val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")
        const val RPM_COOLDOWN_MS = 65_000L
        const val SERVER_COOLDOWN_MS = 30_000L
        const val MODEL_DISABLE_MS = 6 * 60 * 60 * 1000L
        const val KEY_QUARANTINE_MS = 60 * 60 * 1000L
        val SERVER_CODES = setOf(500, 502, 503, 504)
    }
}
