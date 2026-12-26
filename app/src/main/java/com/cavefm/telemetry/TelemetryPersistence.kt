package com.cavefm.telemetry

import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.KeyMetricEntity
import com.cavefm.data.db.TelemetrySampleEntity
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics

/** Periodic Room WAL writer for 15-minute hardware samples and BYOK key metrics (FIX-19). */
internal object TelemetryPersistence {
    private const val RETENTION_30_DAYS_MS = 30L * 24 * 60 * 60 * 1000L

    /** Returns true ONLY when the Room write actually succeeded so callers can retry on failure. */
    suspend fun persist(
        db: CaveFmDatabase,
        now: Long,
        health: DeviceHealth,
        pregenP95Ms: Long,
        metrics: List<KeyModelMetrics>,
    ): Boolean =
        runCatching {
            db.telemetrySampleDao().insert(
                TelemetrySampleEntity(
                    sampledAtEpochMs = now,
                    batteryPct = health.batteryPct,
                    batteryTempC = health.batteryTempC,
                    diskFreeMb = health.diskFreeMb,
                    memoryRssMb = health.memoryRssMb,
                    pregenP95Ms = pregenP95Ms,
                ),
            )
            db.telemetrySampleDao().pruneOlderThan(now - RETENTION_30_DAYS_MS)
            metrics.forEach { m ->
                db.keyMetricDao().upsert(
                    KeyMetricEntity(
                        keyId = m.keyId,
                        modelName = m.modelName,
                        successCount = m.successCount,
                        error429Rpm = m.error429Rpm,
                        error429Rpd = m.error429Rpd,
                        errorOther = m.errorOther,
                        lastUsedEpochMs = m.lastUsedEpochMs,
                        cooldownUntilEpochMs = m.cooldownUntilEpochMs,
                    ),
                )
            }
            true
        }.getOrDefault(false)
}
