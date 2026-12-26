package com.cavefm.brain

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.ZoneId

/** Opaque, order-independent key identifier derived from SHA-256 (never leaks raw secret). */
object KeyFingerprint {
    fun of(rawKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(rawKey.trim().toByteArray(Charsets.UTF_8))
        val hex = digest.take(6).joinToString("") { "%02x".format(it) }
        return "kf_$hex"
    }
}

@Serializable
data class RouterSnapshot(
    val pairCooldowns: Map<String, Long> = emptyMap(),
    val keyQuarantines: Map<String, Long> = emptyMap(),
    val modelDisables: Map<String, Long> = emptyMap(),
)

/** Persists router cooldowns & model disables across process restarts without secrets. */
class RouterStateStore(
    private val store: KeyValueStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): RouterSnapshot =
        runCatching {
            val raw = store.getString(KEY) ?: return RouterSnapshot()
            json.decodeFromString(RouterSnapshot.serializer(), raw)
        }.getOrDefault(RouterSnapshot())

    fun save(snapshot: RouterSnapshot) {
        store.putString(KEY, json.encodeToString(RouterSnapshot.serializer(), snapshot))
    }

    companion object {
        const val KEY = "router_cooldown_state_v1"
    }
}

enum class SynthesisPurpose { LIVE, PREVIEW, BATCH }

@Serializable
data class SynthesisBudgetSnapshot(
    val dayKey: String = "",
    val dailyLimit: Int = 250,
    val nightReserve: Int = 30,
    val liveUsed: Int = 0,
    val previewUsed: Int = 0,
    val batchUsed: Int = 0,
) {
    val totalUsed: Int get() = liveUsed + previewUsed + batchUsed
    val remainingTotal: Int get() = (dailyLimit - totalUsed).coerceAtLeast(0)
}

/**
 * Atomic daily TTS/synthesis budget with separate live/preview/batch tracking and
 * a protected night-shift (23:00–07:00) reserve for LIVE breaks.
 */
class SynthesisBudget(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val zoneId: ZoneId,
    dailyLimit: Int = 250,
    nightReserve: Int = 30,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var limit = dailyLimit.coerceAtLeast(1)
    private var reserve = nightReserve.coerceIn(0, limit)
    private var state: SynthesisBudgetSnapshot = load()

    fun configure(
        dailyLimit: Int,
        nightReserve: Int,
    ) = synchronized(lock) {
        limit = dailyLimit.coerceAtLeast(1)
        reserve = nightReserve.coerceIn(0, limit)
        rolloverIfNeeded()
        state = state.copy(dailyLimit = limit, nightReserve = reserve)
        persist()
    }

    fun canAcquire(purpose: SynthesisPurpose): Boolean =
        synchronized(lock) {
            rolloverIfNeeded()
            val hour = clock.now(zoneId).hour
            val isNightShift = hour >= 23 || hour < 7
            val effectiveCap = if (purpose == SynthesisPurpose.LIVE && isNightShift) limit else (limit - reserve).coerceAtLeast(0)
            state.totalUsed < effectiveCap
        }

    fun tryAcquire(purpose: SynthesisPurpose): Boolean =
        synchronized(lock) {
            rolloverIfNeeded()
            val hour = clock.now(zoneId).hour
            val isNightShift = hour >= 23 || hour < 7
            val effectiveCap = if (purpose == SynthesisPurpose.LIVE && isNightShift) limit else (limit - reserve).coerceAtLeast(0)
            if (state.totalUsed >= effectiveCap) return false
            state =
                when (purpose) {
                    SynthesisPurpose.LIVE -> state.copy(liveUsed = state.liveUsed + 1)
                    SynthesisPurpose.PREVIEW -> state.copy(previewUsed = state.previewUsed + 1)
                    SynthesisPurpose.BATCH -> state.copy(batchUsed = state.batchUsed + 1)
                }
            persist()
            true
        }

    fun snapshot(): SynthesisBudgetSnapshot =
        synchronized(lock) {
            rolloverIfNeeded()
            state
        }

    private fun rolloverIfNeeded() {
        val today = clock.now(zoneId).toLocalDate().toString()
        if (state.dayKey != today) {
            state = SynthesisBudgetSnapshot(dayKey = today, dailyLimit = limit, nightReserve = reserve)
            persist()
        }
    }

    private fun load(): SynthesisBudgetSnapshot {
        val today = clock.now(zoneId).toLocalDate().toString()
        val parsed =
            runCatching {
                val raw = store.getString(KEY) ?: return SynthesisBudgetSnapshot(today, limit, reserve)
                json.decodeFromString(SynthesisBudgetSnapshot.serializer(), raw)
            }.getOrNull()
        return if (parsed != null && parsed.dayKey == today) {
            parsed.copy(dailyLimit = limit, nightReserve = reserve)
        } else {
            SynthesisBudgetSnapshot(today, limit, reserve)
        }
    }

    private fun persist() {
        store.putString(KEY, json.encodeToString(SynthesisBudgetSnapshot.serializer(), state))
    }

    companion object {
        const val KEY = "synthesis_budget_v1"
    }
}
