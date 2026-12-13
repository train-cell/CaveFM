package com.cavefm.audio.dsp

import com.cavefm.domain.model.FxPreset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class BroadcastDspChainAndWavTest {
    private fun testSignal(
        fs: Int = 24000,
        n: Int = 4800,
    ) = FloatArray(n) { (sin(2 * PI * 440.0 * it / fs) * 0.4 + (Random(it).nextFloat() * 2 - 1) * 0.05f).toFloat() }

    @Test
    fun allSixPresetsProduceFiniteNonClippingOutputAt24kHzAnd48kHz() {
        listOf(24000, 48000).forEach { fs ->
            val input = testSignal(fs, fs / 4)
            FxPreset.entries.forEach { preset ->
                val out = BroadcastDspChain.process(input, fs, preset)
                val expectedSize = if (preset == FxPreset.STINGER_CAVE_FX) input.size + (0.090 * fs).toInt() else input.size
                assertEquals("Unexpected frame count for $preset@$fs", expectedSize, out.size)
                assertTrue("$preset@$fs produced NaN/Inf", out.all { it.isFinite() })
                assertTrue("$preset@$fs exceeded -1.5 dBFS ceiling", out.all { abs(it) <= 0.842f })
                val rmsDb = 20 * log10(max(rms(out, 0), 1e-12))
                assertTrue("$preset@$fs output too quiet: ${rmsDb}dB", rmsDb > -25.0)
            }
        }
    }

    @Test
    fun fmBroadcastProcesses20SecondsAt24kHzFast() {
        val fs = 24000
        val input = testSignal(fs, fs * 20)
        // Warm up JIT once, then time.
        BroadcastDspChain.process(testSignal(fs, 2400), fs, FxPreset.FM_BROADCAST)
        val t0 = System.nanoTime()
        val out = BroadcastDspChain.process(input, fs, FxPreset.FM_BROADCAST)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertEquals(input.size, out.size)
        assertTrue("20s DSP took ${elapsedMs}ms (>500ms budget)", elapsedMs < 500)
    }

    @Test
    fun proceduralSfxAreNonSilentBoundedAndCleanlyFaded() {
        val fs = 24000
        val click = ProceduralSfxSynth.generateStaticClick(fs)
        val sweep = ProceduralSfxSynth.generateTuningSweep(fs)
        val drop = ProceduralSfxSynth.generateSubDrop(fs)
        listOf("click" to click, "sweep" to sweep, "drop" to drop).forEach { (name, sfx) ->
            assertTrue("$name silent", sfx.any { abs(it) > 0.01f })
            assertTrue("$name out of bounds", sfx.all { abs(it) <= 1.0f })
            assertTrue("$name not finite", sfx.all { it.isFinite() })
            val tailRmsDb = 20 * log10(max(rms(sfx, sfx.size - (fs / 200)), 1e-12))
            assertTrue("$name tail click ($tailRmsDb dB)", tailRmsDb < -25.0)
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
        val from = (0.7 * fs).toInt()
        val silentDuring = rms(silentMix, from)
        val loudDuring = rms(loudMix, from)
        assertTrue("Bed not ducked under voice: silent=$silentDuring loud=$loudDuring", loudDuring < silentDuring)
        assertTrue(loudMix.all { it.isFinite() && abs(it) <= 0.842f })
    }

    @Test
    fun trimSilenceRemovesDeadAirAndSlapbackPreservesTail() {
        val sr = 24_000
        val padded = FloatArray(sr * 2)
        val speechStart = sr / 2
        val speechEnd = sr
        for (i in speechStart until speechEnd) {
            padded[i] = 0.4f * kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sr).toFloat()
        }
        val trimmed = BroadcastDspChain.trimSilenceAndFade(padded, sr)
        assertTrue("expected dead silence trimmed: ${trimmed.size}", trimmed.size < padded.size / 2)
        assertTrue("fade-in edge must be silent", kotlin.math.abs(trimmed.first()) < 0.01f)
        assertTrue("fade-out edge must be silent", kotlin.math.abs(trimmed.last()) < 0.01f)

        val stinger = BroadcastDspChain.process(trimmed, sr, FxPreset.STINGER_CAVE_FX)
        assertTrue("slapback tail should extend buffer", stinger.size > trimmed.size)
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
        return sqrt(sum / max(count, 1))
    }
}
