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
        end: Int = x.size,
    ): Double {
        var sum = 0.0
        var count = 0
        for (i in skip until end) {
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
        val attenuation = db(rms(output, 960)) - db(rms(input, 960))
        assertTrue("40Hz attenuation only ${attenuation}dB", attenuation < -10.0)
    }

    @Test
    fun highPassPasses1kHzWithinHalfDb() {
        val fs = 24000
        val hp = BiquadFilter.highPass(fs, 85.0)
        val input = sine(1000.0, fs, 4800)
        val output = hp.processBuffer(input)
        val passDb = db(rms(output, 960)) - db(rms(input, 960))
        assertTrue("1kHz passband off by ${passDb}dB", abs(passDb) < 0.5)
    }

    @Test
    fun lowPassAttenuates8kHzAndPasses1kHz() {
        val fs = 24000
        val lp = BiquadFilter.lowPass(fs, 3300.0)
        val hi = sine(8000.0, fs, 4800)
        val hiOut = lp.processBuffer(hi)
        assertTrue("8kHz attenuation too weak", db(rms(hiOut, 960)) - db(rms(hi, 960)) < -12.0)

        val lp2 = BiquadFilter.lowPass(fs, 3300.0)
        val mid = sine(1000.0, fs, 4800)
        val midOut = lp2.processBuffer(mid)
        assertTrue("1kHz passband shifted", abs(db(rms(midOut, 960)) - db(rms(mid, 960))) < 0.5)
    }

    @Test
    fun biquadClampsAboveNyquistSafelyAt24kHz() {
        val lp = BiquadFilter.lowPass(24000, 13500.0)
        val out = lp.processBuffer(sine(1000.0, 24000, 4800, amp = 0.5))
        assertTrue("Filter blew up above Nyquist", out.all { it.isFinite() && abs(it) < 2.0f })
    }

    @Test
    fun peakingEqBoostsAndCutsCenterWhilePreservingOffBand() {
        val fs = 24000
        val boost = BiquadFilter.peakingEq(fs, 3800.0, q = 1.5, gainDb = 3.0)
        val s3800 = sine(3800.0, fs, 4800)
        val boostDb = db(rms(boost.processBuffer(s3800), 960)) - db(rms(s3800, 960))
        assertTrue("3.8kHz boost off: ${boostDb}dB", abs(boostDb - 3.0) < 0.5)

        val boostOff = BiquadFilter.peakingEq(fs, 3800.0, q = 1.5, gainDb = 3.0)
        val s200 = sine(200.0, fs, 4800)
        val offDb = db(rms(boostOff.processBuffer(s200), 960)) - db(rms(s200, 960))
        assertTrue("200Hz off-band shifted: ${offDb}dB", abs(offDb) < 0.3)

        val cut = BiquadFilter.peakingEq(fs, 320.0, q = 1.4, gainDb = -3.0)
        val s320 = sine(320.0, fs, 9600)
        val cutDb = db(rms(cut.processBuffer(s320), 2400)) - db(rms(s320, 2400))
        assertTrue("320Hz cut off: ${cutDb}dB", abs(cutDb - (-3.0)) < 0.5)
    }

    @Test
    fun limiterEnforcesStrictMinus1p5dBfsCeiling() {
        val burst = sine(1000.0, 24000, 2400, amp = 2.5) // +8 dBFS overload
        val limited = DynamicsProcessor.limit(burst, -1.5)
        assertTrue("Limiter exceeded -1.5 dBFS", limited.all { it.isFinite() && abs(it) <= 0.842f })
        assertTrue(limited.any { abs(it) > 0.8f })
    }

    @Test
    fun softClipIsBoundedAndWarm() {
        val burst = sine(440.0, 24000, 2400, amp = 2.0)
        val clipped = DynamicsProcessor.softClip(burst, 1.25)
        assertTrue(clipped.all { abs(it) <= 1.2f })
        assertTrue(clipped.any { abs(it) > 0.9f })
        assertTrue(clipped.maxOf { abs(it) } < burst.maxOf { abs(it) })
    }

    @Test
    fun compressorCompressesLoudWithoutDiscontinuousDropAtThreshold() {
        val fs = 24000
        // Quiet (-30 dBFS, amp=0.045) below -18 dB threshold -> only makeup gain (+0 dB here), NO attenuation!
        val quiet = sine(440.0, fs, 4800, amp = 0.045)
        val quietOut = DynamicsProcessor.compress(quiet, fs, thresholdDb = -18.0, ratio = 4.0, makeupDb = 0.0)
        val quietDelta = db(rms(quietOut, 1200)) - db(rms(quiet, 1200))
        assertTrue("Quiet signal below threshold was altered by ${quietDelta}dB", abs(quietDelta) < 0.5)

        // Just above threshold (-16 dBFS, amp=0.22): must be ~-1.5 dB reduction, NOT a -18 dB discontinuity!
        val near = sine(440.0, fs, 4800, amp = 0.22)
        val nearOut = DynamicsProcessor.compress(near, fs, thresholdDb = -18.0, ratio = 4.0, makeupDb = 0.0)
        val nearDelta = db(rms(nearOut, 1200)) - db(rms(near, 1200))
        assertTrue("Discontinuity near threshold: ${nearDelta}dB", nearDelta in -5.0..0.0)

        // Loud (-2 dBFS, amp=0.9): significantly reduced dynamic range vs quiet.
        val loud = sine(440.0, fs, 4800, amp = 0.9)
        val loudOut = DynamicsProcessor.compress(loud, fs, thresholdDb = -18.0, ratio = 4.0, makeupDb = 0.0)
        val loudDelta = db(rms(loudOut, 1200)) - db(rms(loud, 1200))
        assertTrue("Loud signal not compressed enough: ${loudDelta}dB", loudDelta < -8.0)
    }

    @Test
    fun normalizeLoudnessGatesSilenceAndHitsTargetOnActiveSpeech() {
        val fs = 24000
        val rnd = Random(1234)
        // 1s silence + 1s quiet speech (-28 dBFS) + 1s silence.
        val signal =
            FloatArray(fs * 3) { i ->
                if (i in fs until fs * 2) (rnd.nextFloat() * 2f - 1f) * 0.069f else 0f
            }
        val normalized = DynamicsProcessor.normalizeLoudness(signal, fs, targetRmsDb = -14.0, ceilingDb = -1.5)
        val activeRmsDb = db(rms(normalized, fs + 480, fs * 2 - 480))
        assertTrue("Active speech RMS ${activeRmsDb}dB not within ±1.5dB of -14dB", abs(activeRmsDb - (-14.0)) < 1.5)
        assertTrue("Peak exceeded -1.5 dBFS", normalized.all { abs(it) <= 0.842f })
    }
}
