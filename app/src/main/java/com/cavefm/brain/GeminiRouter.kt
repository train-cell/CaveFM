package com.cavefm.brain

import com.cavefm.core.TimeProvider
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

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
    private val pairCooldown = mutableMapOf<Pair<String, String>, Long>()
    private val keyQuarantine = mutableMapOf<String, Long>()
    private val modelDisabledUntil = mutableMapOf<String, Long>()
    private val rrCursor = mutableMapOf<String, Int>()

    val alerts = mutableListOf<StationAlertEvent>()

    fun selectLlm(): RouterSelection = select(llmModels)

    fun selectTts(): RouterSelection = select(ttsModels)

    private fun select(models: List<String>): RouterSelection {
        val now = clock.epochMillis()
        var attempts = 0
        for (model in models) {
            if ((modelDisabledUntil[model] ?: 0L) > now) continue
            val available = keys.filter { isKeyUsable(it, model, now) }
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
    ) {
        pairCooldown.remove(keyId to model)
    }

    /**
     * Deterministic HTTP error classification. Returns the cooldown applied
     * (0 when the error disables a model or quarantines a key instead).
     */
    fun recordError(
        keyId: String,
        model: String,
        httpCode: Int,
        body: String,
    ): Long {
        val now = clock.epochMillis()
        return when {
            httpCode == 429 && isDailyQuota(body) -> {
                val until = nextPacificMidnightPlus5(now)
                pairCooldown[keyId to model] = until
                until - now
            }
            httpCode == 429 -> {
                pairCooldown[keyId to model] = now + RPM_COOLDOWN_MS
                RPM_COOLDOWN_MS
            }
            httpCode in SERVER_CODES -> {
                pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
                SERVER_COOLDOWN_MS
            }
            (httpCode == 404 || httpCode == 400) && isModelMissing(body) -> {
                modelDisabledUntil[model] = now + MODEL_DISABLE_MS
                MODEL_DISABLE_MS
            }
            httpCode == 401 || httpCode == 403 -> {
                keyQuarantine[keyId] = now + KEY_QUARANTINE_MS
                alerts.add(StationAlertEvent.KeyInvalid(keyId))
                KEY_QUARANTINE_MS
            }
            else -> {
                pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
                SERVER_COOLDOWN_MS
            }
        }
    }

    fun recordIoError(
        keyId: String,
        model: String,
    ): Long {
        val now = clock.epochMillis()
        pairCooldown[keyId to model] = now + SERVER_COOLDOWN_MS
        return SERVER_COOLDOWN_MS
    }

    fun cooldownRemaining(
        keyId: String,
        model: String,
        now: Long = clock.epochMillis(),
    ): Long = ((pairCooldown[keyId to model] ?: 0L) - now).coerceAtLeast(0L)

    fun isModelDisabled(
        model: String,
        now: Long = clock.epochMillis(),
    ): Boolean = (modelDisabledUntil[model] ?: 0L) > now

    fun isKeyQuarantined(
        keyId: String,
        now: Long = clock.epochMillis(),
    ): Boolean = (keyQuarantine[keyId] ?: 0L) > now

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
