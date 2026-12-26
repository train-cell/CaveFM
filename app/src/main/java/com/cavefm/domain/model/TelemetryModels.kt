package com.cavefm.domain.model

/** Rolling latency statistics for one pipeline stage. */
data class LatencyStats(
    val last: Long = 0,
    val avg: Long = 0,
    val p50: Long = 0,
    val p95: Long = 0,
    val count: Int = 0,
)

/** Health of one (key, model) pair in the BYOK pool. */
data class KeyModelMetrics(
    val keyId: String,
    val modelName: String,
    val successCount: Int = 0,
    val error429Rpm: Int = 0,
    val error429Rpd: Int = 0,
    val errorOther: Int = 0,
    val lastUsedEpochMs: Long = 0,
    val cooldownUntilEpochMs: Long = 0,
) {
    fun isCooledDownAt(nowEpochMs: Long): Boolean = cooldownUntilEpochMs <= nowEpochMs
}

/** Output routing category without collecting personal device names or identifiers (NEW-18). */
enum class OutputCategory { SPEAKER, HEADPHONES, BLUETOOTH, UNKNOWN }

/** Live device + service health for the 24/7 Android host. */
data class DeviceHealth(
    val batteryPct: Int = -1,
    val batteryTempC: Float = -1f,
    val isCharging: Boolean = false,
    val chargingSource: String = "UNPLUGGED",
    val diskFreeMb: Long = -1,
    val cacheMb: Long = 0,
    val cacheFiles: Int = 0,
    /** Real process RSS (VmRSS / PSS) in MB when readable, else heap fallback. */
    val memoryRssMb: Long = 0,
    /** JVM + native heap allocation in MB, tracked separately from RSS (FIX-20). */
    val heapMb: Long = 0,
    val btSpeakerName: String? = null,
    val outputCategory: OutputCategory = OutputCategory.UNKNOWN,
    /** Monotonic process/probe uptime in seconds (FIX-20). */
    val uptimeSec: Long = 0,
)

/** Aggregated observability snapshot pushed to the Telemetry screen. */
data class TelemetrySnapshot(
    val llm: LatencyStats = LatencyStats(),
    val tts: LatencyStats = LatencyStats(),
    val dsp: LatencyStats = LatencyStats(),
    val totalPregen: LatencyStats = LatencyStats(),
    val autoPregen: LatencyStats = LatencyStats(),
    val spotifyPoll: LatencyStats = LatencyStats(),
    val pollBySource: Map<String, LatencyStats> = emptyMap(),
    val breaksAiredByType: Map<String, Int> = emptyMap(),
    val peakDb: Float? = null,
    val lufs: Float? = null,
    val underruns: Int? = null,
    val failures: Map<String, Int> = emptyMap(),
    val pregenHits: Int = 0,
    val pregenMissedDeadlines: Int = 0,
    /** FIX-13: prepared fallback clips (legacy compatibility name). */
    val offlineFallbacks: Int = 0,
    /** FIX-13: fallback clips that actually aired. */
    val offlineFallbacksAired: Int = 0,
    /** FIX-13: fallback clips prepared but cancelled before airing. */
    val offlineFallbacksCancelled: Int = 0,
    /** FIX-13: fallback cancellations broken down by bounded cause label. */
    val offlineFallbacksCancelledByCause: Map<String, Int> = emptyMap(),
    val scriptRepairs: Int = 0,
    val keyMetrics: List<KeyModelMetrics> = emptyList(),
    val device: DeviceHealth = DeviceHealth(),
    /** FIX-19: dropped events per queue; non-empty signals a visible gap. */
    val queueDrops: Map<String, Int> = emptyMap(),
    /** FIX-19: epoch ms of last confirmed telemetry DB write (0 = never). */
    val lastGoodWriteEpochMs: Long = 0L,
    /** FIX-20: monotonic broadcast active seconds (0 while station is stopped). */
    val broadcastUptimeSec: Long = 0L,
    /** FIX-20: monotonic seconds of confirmed playing audio. */
    val confirmedPlaybackSec: Long = 0L,
) {
    /** Pre-generation timeliness on timed automatic attempts. NaN = no observations. */
    val preGenSlaPercent: Float
        get() {
            val total = pregenHits + pregenMissedDeadlines
            return if (total == 0) Float.NaN else pregenHits * 100f / total
        }
}

/** Station-level alerts surfaced in the UI and diagnostics export. */
sealed interface StationAlert {
    data class ThermalWarning(
        val tempC: Float,
    ) : StationAlert

    data class ThermalCritical(
        val tempC: Float,
    ) : StationAlert

    data class KeyInvalid(
        val keyId: String,
    ) : StationAlert

    data class DiskLow(
        val freeMb: Long,
    ) : StationAlert

    data class AllProvidersExhausted(
        val attempts: Int,
    ) : StationAlert

    data object BluetoothDisconnected : StationAlert

    data object SpotifyReauthRequired : StationAlert
}
