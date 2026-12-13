package com.cavefm.telemetry

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.SecretRedactor
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Skeptical telemetry tests: real rolling-window percentile math, ring-buffer
 * eviction, Zero-Dead-Air SLA, the 42.0 °C thermal hysteresis state machine
 * (clears at <= 39.5 °C), low-disk alerts, and zero-secret diagnostics export.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelemetryAndThermalProbeTest {
    @Test
    fun rollingWindowComputesExactPercentiles() {
        val collector = TelemetryCollector()
        repeat(100) { collector.recordLlm((it + 1) * 100L) }
        val stats = collector.snapshot.value.llm
        assertEquals(100, stats.count)
        assertEquals(10000L, stats.last)
        assertEquals(5050L, stats.avg)
        assertEquals(5000L, stats.p50)
        assertEquals(9500L, stats.p95)
    }

    @Test
    fun rollingWindowEvictsBeyondCapacity() {
        val collector = TelemetryCollector(capacity = 10)
        repeat(150) { collector.recordTts(1000L + it) }
        val stats = collector.snapshot.value.tts
        assertEquals(10, stats.count)
        assertEquals(1149L, stats.last)
        assertEquals(1144L, stats.avg)
    }

    @Test
    fun slaPercentIsHitsOverTotalAttempts() {
        val collector = TelemetryCollector()
        repeat(9) { collector.recordPregenHit() }
        collector.recordPregenMissedDeadline()
        assertEquals(90.0f, collector.snapshot.value.preGenSlaPercent, 0.001f)
        assertEquals(100f, TelemetrySnapshot().preGenSlaPercent, 0.001f)
    }

    private fun probe(): DeviceHealthProbe =
        DeviceHealthProbe(
            context = ApplicationProvider.getApplicationContext<Context>(),
            clock = FakeClock(),
            batteryReader = { null },
        )

    @Test
    fun thermalWarningFiresAt42HoldsThroughHysteresisAndClearsAt39p5() =
        runTest {
            val probe = probe()
            val seen = mutableListOf<StationAlert>()
            val job = launch { probe.alerts.collect { seen.add(it) } }
            runCurrent()

            assertFalse(probe.guardThermal(41.9f))
            assertTrue(probe.guardThermal(42.0f))
            assertTrue(probe.isThermalActive())
            // Still warm (<45°C critical) -> no duplicate warning emit.
            assertTrue(probe.guardThermal(43.5f))
            // Hysteresis band (40.5°C > 39.5°C) -> remains active to prevent flapping!
            assertTrue(probe.guardThermal(40.5f))
            assertTrue(probe.isThermalActive())
            // Drops to <= 39.5°C -> clears cleanly.
            assertFalse(probe.guardThermal(39.5f))
            assertFalse(probe.isThermalActive())
            runCurrent()
            job.cancel()
            assertEquals(listOf(StationAlert.ThermalWarning(42.0f)), seen)
        }

    @Test
    fun lowDiskAlertFiresBelow500MbAndClearsAbove() =
        runTest {
            val probe = probe()
            val seen = mutableListOf<StationAlert>()
            val job = launch { probe.alerts.collect { seen.add(it) } }
            runCurrent()

            assertFalse(probe.guardDisk(5000))
            assertTrue(probe.guardDisk(499))
            assertTrue(probe.isDiskLowActive())
            assertFalse(probe.guardDisk(501))
            assertFalse(probe.isDiskLowActive())
            runCurrent()
            job.cancel()
            assertEquals(listOf(StationAlert.DiskLow(499L)), seen)
        }

    @Test
    fun diagnosticsJsonAndPrometheusContainZeroSecretsAndScrubAiza() {
        val strayKey = "AIzaSyAccidentalLeak1234567890abcd"
        val snapshot =
            TelemetrySnapshot(
                llm = LatencyStats(last = 10, avg = 10, p50 = 10, p95 = 10, count = 1),
                pregenHits = 3,
                pregenMissedDeadlines = 1,
                offlineFallbacks = 2,
                scriptRepairs = 1,
                breaksAiredByType = mapOf("STINGER" to 4),
                keyMetrics =
                    listOf(
                        KeyModelMetrics(
                            keyId = "key_0",
                            modelName = "gemini-3.8-flash",
                            successCount = 7,
                            error429Rpm = 2,
                            cooldownUntilEpochMs = 999L,
                        ),
                    ),
                device = DeviceHealth(batteryPct = 80, batteryTempC = 36.5f, diskFreeMb = 9000, uptimeSec = 3600),
            )
        val redactor = SecretRedactor().apply { register(strayKey) }
        val json = DiagnosticsExporter.redactedJson(snapshot, StationSettings(stationName = "CaveFM $strayKey"), redactor)
        assertTrue(json.contains("key_0"))
        assertTrue(json.contains("gemini-3.8-flash"))
        assertFalse("raw key leaked into JSON", json.contains(strayKey))
        assertFalse("AIza leaked into JSON", json.contains("AIza"))

        val prom = DiagnosticsExporter.prometheusText(snapshot, redactor)
        assertTrue(prom.contains("cavefm_pregen_sla_percent 75.0"))
        assertTrue(prom.contains("cavefm_breaks_aired_total{segment=\"STINGER\"} 4"))
        assertTrue(prom.contains("cavefm_battery_temp_celsius 36.5"))
        assertTrue(prom.contains("cavefm_uptime_seconds 3600"))
        assertFalse("raw key leaked into prometheus", prom.contains("AIza"))
    }

    @Test
    fun thermalCriticalFiresAt45CAndMissingBreaksDirReportsZeroFiles() =
        runTest {
            val probe =
                DeviceHealthProbe(
                    context = ApplicationProvider.getApplicationContext<Context>(),
                    clock = FakeClock(),
                    batteryReader = { BatterySnapshot(80, 45.2f, true, "AC") },
                )
            val seen = mutableListOf<StationAlert>()
            val job = launch { probe.alerts.collect { seen.add(it) } }
            runCurrent()
            probe.poll()
            runCurrent()
            job.cancel()
            assertTrue(seen.any { it is StationAlert.ThermalCritical })
            assertEquals(0, probe.health.value.cacheFiles)
            assertEquals("AC", probe.health.value.chargingSource)
        }
}
