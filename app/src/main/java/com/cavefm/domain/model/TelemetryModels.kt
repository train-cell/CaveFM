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

/** Live device + service health for the 24/7 Android host. */
data class DeviceHealth(
    val batteryPct: Int = -1,
    val batteryTempC: Float = -1f,
    val isCharging: Boolean = false,
    val chargingSource: String = "UNPLUGGED",
    val diskFreeMb: Long = -1,
    val cacheMb: Long = 0,
    val cacheFiles: Int = 0,
    val memoryRssMb: Long = 0,
    val btSpeakerName: String? = null,
    val uptimeSec: Long = 0,
)

/** Aggregated observability snapshot pushed to the Telemetry screen. */
data class TelemetrySnapshot(
    val llm: LatencyStats = LatencyStats(),
    val tts: LatencyStats = LatencyStats(),
    val dsp: LatencyStats = LatencyStats(),
    val totalPregen: LatencyStats = LatencyStats(),
    val spotifyPoll: LatencyStats = LatencyStats(),
    val breaksAiredByType: Map<String, Int> = emptyMap(),
    val peakDb: Float? = null,
    val lufs: Float? = null,
    val underruns: Int? = null,
    val failures: Map<String, Int> = emptyMap(),
    val pregenHits: Int = 0,
    val pregenMissedDeadlines: Int = 0,
    val offlineFallbacks: Int = 0,
    val scriptRepairs: Int = 0,
    val keyMetrics: List<KeyModelMetrics> = emptyList(),
    val device: DeviceHealth = DeviceHealth(),
) {
    /** Pre-generation readiness. NaN denotes an empty observation window. */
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
