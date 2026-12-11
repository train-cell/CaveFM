package com.cavefm.audio.dsp

import com.cavefm.domain.model.FxPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Six mastering presets + bed sidechain mixer, all pure Kotlin on FloatArray.
 * One working buffer per clip. Only the echo tail extends the result.
 */
object BroadcastDspChain {
    fun process(
        samples: FloatArray,
        sampleRate: Int,
        preset: FxPreset,
    ): FloatArray = master(samples.copyOf(), sampleRate, preset)

    fun master(
        buffer: FloatArray,
        sampleRate: Int,
        preset: FxPreset,
    ): FloatArray {
        var out = buffer
        when (preset) {
            FxPreset.FM_BROADCAST -> {
                out = BiquadFilter.highPass(sampleRate, 85.0).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 130.0, 1.2, 2.5).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 320.0, 1.4, -1.5).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 3800.0, 1.5, 2.4).processInPlace(out)
                out = DynamicsProcessor.compress(out, sampleRate, inPlace = true)
                out = DynamicsProcessor.normalizeLoudness(out, sampleRate, inPlace = true)
            }
            FxPreset.PIRATE_GRITTY -> {
                out = BiquadFilter.highPass(sampleRate, 85.0).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 130.0, 1.2, 2.5).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 320.0, 1.4, -1.5).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 3800.0, 1.5, 2.4).processInPlace(out)
                out = DynamicsProcessor.softClip(out, 1.3, inPlace = true)
                // Keep cutoff strictly below Nyquist at 24 kHz TTS output (10.5 kHz pirate FM roll-off).
                out = BiquadFilter.lowPass(sampleRate, min(10500.0, sampleRate * 0.44)).processInPlace(out)
                out = DynamicsProcessor.compress(out, sampleRate, inPlace = true)
                out = DynamicsProcessor.normalizeLoudness(out, sampleRate, inPlace = true)
            }
            FxPreset.LATE_NIGHT_INTIMATE -> {
                out = BiquadFilter.highPass(sampleRate, 75.0).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 115.0, 1.1, 3.4).processInPlace(out)
                out = BiquadFilter.peakingEq(sampleRate, 3400.0, 1.4, 1.5).processInPlace(out)
                out = DynamicsProcessor.compress(out, sampleRate, thresholdDb = -20.0, ratio = 2.8, inPlace = true)
                out = DynamicsProcessor.normalizeLoudness(out, sampleRate, inPlace = true)
            }
            FxPreset.CLEAN_STUDIO -> {
                out = BiquadFilter.highPass(sampleRate, 70.0).processInPlace(out)
                out = DynamicsProcessor.compress(out, sampleRate, thresholdDb = -20.0, ratio = 2.2, inPlace = true)
                out = DynamicsProcessor.normalizeLoudness(out, sampleRate, inPlace = true)
            }
            FxPreset.STINGER_CAVE_FX -> {
                out = master(out, sampleRate, FxPreset.FM_BROADCAST)
                out = slapbackDelay(out, sampleRate)
                out = DynamicsProcessor.limit(out, inPlace = true)
            }
            FxPreset.TELEPHONE_CALLER -> {
                out = BiquadFilter.highPass(sampleRate, 320.0).processInPlace(out)
                out = BiquadFilter.lowPass(sampleRate, 3300.0).processInPlace(out)
                out = quantize10Bit(out)
                out = DynamicsProcessor.compress(out, sampleRate, thresholdDb = -22.0, ratio = 5.0, inPlace = true)
                out = DynamicsProcessor.limit(out, inPlace = true)
            }
        }
        return out
    }

    /** Dual-tap cave slapback: 45 ms @ 0.22 + 90 ms @ 0.12 (preserves tail). */
    private fun slapbackDelay(
        samples: FloatArray,
        sampleRate: Int,
    ): FloatArray {
        val tap1 = (0.045 * sampleRate).roundToInt()
        val tap2 = (0.090 * sampleRate).roundToInt()
        val out = FloatArray(samples.size + tap2)
        for (i in out.indices) {
            var v = if (i < samples.size) samples[i] else 0f
            if (i >= tap1 && i - tap1 < samples.size) v += samples[i - tap1] * 0.22f
            if (i >= tap2 && i - tap2 < samples.size) v += samples[i - tap2] * 0.12f
            out[i] = v
        }
        return out
    }

    /**
     * Trims dead leading/trailing TTS silence (below -48 dBFS) while preserving
     * a 40 ms breath pad and applying 10 ms raised-cosine edge fades so
     * Spotify isn't ducked over dead air and speakers never click.
     */
    fun trimSilenceAndFade(
        samples: FloatArray,
        sampleRate: Int,
    ): FloatArray {
        if (samples.isEmpty()) return samples
        val threshold = 0.004f
        val first = samples.indexOfFirst { abs(it) >= threshold }
        if (first < 0) return samples
        val last = samples.indexOfLast { abs(it) >= threshold }
        val leadPad = (0.045 * sampleRate).roundToInt()
        val tailPad = (0.140 * sampleRate).roundToInt()
        val start = (first - leadPad).coerceAtLeast(0)
        val end = (last + tailPad).coerceAtMost(samples.lastIndex)
        val out = samples.copyOfRange(start, end + 1)
        val fadeIn = (0.010 * sampleRate).roundToInt().coerceAtMost(out.size / 2)
        val fadeOut = (0.025 * sampleRate).roundToInt().coerceAtMost(out.size / 2)
        for (i in 0 until fadeIn) {
            out[i] *= (0.5 * (1.0 - cos(PI * i / fadeIn))).toFloat()
        }
        for (i in 0 until fadeOut) {
            out[out.lastIndex - i] *= (0.5 * (1.0 - cos(PI * i / fadeOut))).toFloat()
        }
        return out
    }

    /** Subtle 10-bit quantisation grit for the telephone caller preset. */
    private fun quantize10Bit(samples: FloatArray): FloatArray {
        val levels = 512.0
        for (i in samples.indices) samples[i] = (samples[i] * levels).roundToInt() / levels.toFloat()
        return samples
    }

    /**
     * Sidechain bed mixer: loops [bed] to voice + 1.6 s tail, 0.6 s fade-in /
     * 0.8 s fade-out, ducks the bed -18 dB while the DJ speaks and swells in
     * pauses, then sums and brickwall-limits.
     */
    fun mixWithBed(
        voice: FloatArray,
        bed: FloatArray,
        sampleRate: Int,
        bedDuckDb: Float = -18f,
    ): FloatArray {
        val tail = (1.6 * sampleRate).toInt()
        val total = voice.size + tail
        val bedLooped = FloatArray(total)
        if (bed.isNotEmpty()) {
            var pos = 0
            while (pos < total) {
                val take = min(bed.size, total - pos)
                System.arraycopy(bed, 0, bedLooped, pos, take)
                pos += take
            }
        }
        val fadeIn = (0.6 * sampleRate).toInt().coerceAtMost(total)
        val fadeOut = (0.8 * sampleRate).toInt().coerceAtMost(total)
        for (i in 0 until fadeIn) bedLooped[i] *= i / fadeIn.toFloat()
        for (i in 0 until fadeOut) bedLooped[total - 1 - i] *= i / fadeOut.toFloat()

        val duckGain = 10.0.pow(bedDuckDb.toDouble() / 20.0).toFloat()
        val attack = exp(-1.0 / (0.05 * sampleRate))
        val release = exp(-1.0 / (0.3 * sampleRate))
        val gainSmoothAttack = exp(-1.0 / (0.03 * sampleRate)).toFloat()
        val gainSmoothRelease = exp(-1.0 / (0.25 * sampleRate)).toFloat()
        val out = FloatArray(total)
        var env = 0.0
        var smoothGain = 1.0f
        for (i in 0 until total) {
            val v = if (i < voice.size) voice[i] else 0f
            val absV = abs(v.toDouble())
            val coeff = if (absV > env) attack else release
            env = coeff * env + (1 - coeff) * absV
            val targetGain = if (env > 0.01) duckGain else 1.0f
            val gCoeff = if (targetGain < smoothGain) gainSmoothAttack else gainSmoothRelease
            smoothGain = gCoeff * smoothGain + (1f - gCoeff) * targetGain
            out[i] = v + bedLooped[i] * smoothGain
        }
        return DynamicsProcessor.limit(out, inPlace = true)
    }
}
