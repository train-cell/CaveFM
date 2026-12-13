package com.cavefm.audio.dsp

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Real signal-processing math tests — no mocks, synthesized PCM only. */
class BiquadAndDynamicsDspTest {
    private fun sine(
        freqHz: Double,
        fs: Int,
        n: Int,
        amp: Double = 1.0,
    ) = FloatArray(n) { (amp * sin(2 * PI * freqHz * it / fs)).toFloat() }

    private fun rms(
        x: FloatArray,
        skip: Int = 0,
    ): Double {
        var sum = 0.0
        var count = 0
        for (i in skip until x.size) {
            sum += x[i].toDouble() * x[i]
            count++
        }
        return sqrt(sum / max(count, 1))
    }

    private fun db(x: Double) = 20 * log10(max(x, 1e-12))

    @Test
    fun highPassAttenuates40HzByMoreThan10dB() {
        val fs = 24000
        val hp = BiquadFilter.highPass(fs, 85.0)
        val input = sine(40.0, fs, 4800)
        val output = hp.processBuffer(input)
        val inRms = rms(input, 960)
        val outRms = rms(output, 960)
        val attenuation = db(outRms) - db(inRms)
        assertTrue("40Hz attenuation only ${attenuation}dB", attenuation < -10.0)
    }

    @Test
    fun highPassPasses1kHzWithinOneDb() {
        val fs = 24000
        val hp = BiquadFilter.highPass(fs, 85.0)
        val input = sine(1000.0, fs, 4800)
        val output = hp.processBuffer(input)
        val passDb = db(rms(output, 960)) - db(rms(input, 960))
        assertTrue("1kHz passband off by ${passDb}dB", abs(passDb) < 1.0)
    }

    @Test
    fun lowPassAttenuates10kHz() {
        val fs = 24000
        val lp = BiquadFilter.lowPass(fs, 3300.0)
        val input = sine(10000.0, fs, 4800)
        val output = lp.processBuffer(input)
        val attenuation = db(rms(output, 960)) - db(rms(input, 960))
        assertTrue("10kHz attenuation only ${attenuation}dB", attenuation < -10.0)
    }

    @Test
    fun peakingEqBoostsCenterFrequency() {
        val fs = 24000
        val eq = BiquadFilter.peakingEq(fs, 1000.0, q = 1.0, gainDb = 6.0)
        val input = sine(1000.0, fs, 4800)
        val output = eq.processBuffer(input)
        val gainDb = db(rms(output, 960)) - db(rms(input, 960))
        assertTrue("Peaking EQ gain only ${gainDb}dB", gainDb > 3.0)
    }

    @Test
    fun limiterEnforcesPeakCeiling() {
        val burst = sine(1000.0, 24000, 2400, amp = 1.0) // 0dBFS
        val limited = DynamicsProcessor.limit(burst, -1.5)
        val ceiling = 0.842f
        assertTrue("Limiter exceeded ceiling", limited.all { abs(it) <= ceiling })
        assertTrue(limited.any { abs(it) > 0.8f }) // actually limiting, not silent
    }

    @Test
    fun softClipIsBoundedAndWarm() {
        val burst = sine(440.0, 24000, 2400, amp = 2.0) // over full scale
        val clipped = DynamicsProcessor.softClip(burst, 1.25)
        // tanh(x*drive)/tanh(drive) saturates toward 1/tanh(1.25) ~= 1.16.
        assertTrue(clipped.all { abs(it) <= 1.2f })
        assertTrue(clipped.any { abs(it) > 0.9f })
        assertTrue("Soft clip should tame peaks", peakOf(clipped) < peakOf(burst))
    }

    private fun peakOf(x: FloatArray) = x.maxOf { abs(it) }

    @Test
    fun normalizeLoudnessLandsWithin1p5dBOfTarget() {
        val rnd = Random(1234)
        val noise = FloatArray(24000) { (rnd.nextFloat() * 2 - 1).toFloat() * 0.05f } // ~-30dBFS
        val normalized = DynamicsProcessor.normalizeLoudness(noise, 24000, targetRmsDb = -14.0, ceilingDb = -1.5)
        val outRmsDb = db(rms(normalized, 480))
        assertTrue("Output RMS ${outRmsDb}dB not near -14dB", abs(outRmsDb - (-14.0)) < 1.5)
    }

    @Test
    fun compressorReducesLoudBursts() {
        val loud = sine(440.0, 24000, 4800, amp = 0.9)
        val compressed = DynamicsProcessor.compress(loud, 24000)
        assertTrue(db(rms(compressed, 960)) < db(rms(loud, 960)))
    }
}
