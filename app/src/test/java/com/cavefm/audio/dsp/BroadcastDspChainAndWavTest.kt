package com.cavefm.audio.dsp

import com.cavefm.domain.model.FxPreset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

class BroadcastDspChainAndWavTest {
    private fun testSignal(n: Int = 4800) =
        FloatArray(n) { (sin(2 * 3.14159 * 440 * it / 24000) * 0.4 + (Random(it).nextFloat() * 2 - 1) * 0.05f).toFloat() }

    @Test
    fun allSixPresetsProduceFiniteNonClippingOutput() {
        val input = testSignal()
        // 48 kHz keeps PIRATE_GRITTY's 13.5 kHz low-pass below Nyquist (stable biquad).
        FxPreset.entries.forEach { preset ->
            val out = BroadcastDspChain.process(input, 48000, preset)
            assertEquals("Frame count changed for $preset", input.size, out.size)
            assertTrue("$preset produced NaN/Inf", out.all { it.isFinite() })
            assertTrue("$preset clipped above full scale", out.all { abs(it) <= 1.0f })
        }
    }

    @Test
    fun proceduralSfxAreNonSilentAndBounded() {
        val fs = 24000
        val click = ProceduralSfxSynth.generateStaticClick(fs)
        val sweep = ProceduralSfxSynth.generateTuningSweep(fs)
        val drop = ProceduralSfxSynth.generateSubDrop(fs)
        listOf("click" to click, "sweep" to sweep, "drop" to drop).forEach { (name, sfx) ->
            assertTrue("$name silent", sfx.any { abs(it) > 0.01f })
            assertTrue("$name out of bounds", sfx.all { abs(it) <= 1.0f })
            assertTrue("$name not finite", sfx.all { it.isFinite() })
        }
        assertEquals((0.28 * fs).toInt(), click.size)
        assertEquals((0.55 * fs).toInt(), sweep.size)
        assertEquals((0.80 * fs).toInt(), drop.size)
    }

    @Test
    fun wavRoundTripPreservesSamplesAndHeader() {
        val samples = shortArrayOf(0, 1, -1, 32767, -32768, 12345, -12345)
        val bytes = WavCodec.encode(samples, 24000)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        val decoded = WavCodec.decode(bytes)
        assertArrayEquals(samples, decoded.samples)
        assertEquals(24000, decoded.sampleRate)
        assertEquals(1, decoded.channels)
    }

    @Test
    fun resample24kTo48kPreservesDuration() {
        val samples = ShortArray(24000) { it.toShort() }
        val up = WavCodec.resample(samples, 24000, 48000)
        assertEquals(48000, up.size)
    }

    @Test
    fun mixWithBedDucksBedBelowVoiceDuringSpeech() {
        val fs = 24000
        val bed = FloatArray(fs) { 0.5f }
        val silentVoice = FloatArray(fs) { 0f }
        val loudVoice = FloatArray(fs) { 0.1f }
        val silentMix = BroadcastDspChain.mixWithBed(silentVoice, bed, fs, -18f)
        val loudMix = BroadcastDspChain.mixWithBed(loudVoice, bed, fs, -18f)
        // Measure after the 0.6s bed fade-in, during sustained voice.
        val from = (0.7 * fs).toInt()
        val silentDuring = rms(silentMix, from)
        val loudDuring = rms(loudMix, from)
        assertTrue("Bed not ducked under voice: silent=$silentDuring loud=$loudDuring", loudDuring < silentDuring)
        assertTrue(loudMix.all { it.isFinite() })
    }

    private fun rms(
        x: FloatArray,
        from: Int,
    ): Double {
        var sum = 0.0
        var count = 0
        for (i in from until x.size) {
            sum += x[i].toDouble() * x[i]
            count++
        }
        return kotlin.math.sqrt(sum / max(count, 1))
    }
}
