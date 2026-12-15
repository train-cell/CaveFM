package com.cavefm.telemetry

import com.cavefm.audio.dsp.ProgramMeter
import com.cavefm.data.db.BreakEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sin

class DeliveryMetricsTest {
    @Test fun oneKilohertzAndSilence() {
        val sound = FloatArray(48000) { (.5 * sin(Math.PI * it / 24)).toFloat() }
        val quality = ProgramMeter.read(sound, 48000)
        assertEquals(-6.02, quality.peakDb!!.toDouble(), .05)
        assertEquals(-9.02, quality.lufs!!.toDouble(), .15)
        assertNull(ProgramMeter.read(FloatArray(48000), 48000).lufs)
    }

    @Test fun deliveryAndReadinessUseDifferentDenominators() {
        val ready = BreakEvent("test", 100, "aired", true, "STINGER", 150, 200, 300, "live", 50)
        val data =
            listOf(
                ready,
                ready.copy(status = "stopped"),
                ready.copy(automatic = false),
                ready.copy(source = "fallback"),
                ready.copy(status = "deadline", readyMs = null),
                ready.copy(status = "playing", endedMs = null),
            )
        val totals = DeliveryMetrics.from(data)
        assertEquals(2, totals.ready)
        assertEquals(3, totals.eligible)
        assertEquals(1, totals.original)
        assertEquals(1, totals.fallback)
        assertEquals(1, totals.unknown)
        assertEquals(1, totals.failed)
        assertEquals(50L, totals.marginP10)
        assertNull(DeliveryMetrics.from(emptyList()).marginP10)
    }
}
