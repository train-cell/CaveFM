package com.cavefm.audio.dsp

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/** Broadcast dynamics: compressor, soft clipper, brickwall limiter, loudness normaliser. */
object DynamicsProcessor {
    private const val EPS = 1e-9

    /** Feed-forward compressor with exponential attack/release envelope and makeup gain. */
    fun compress(
        samples: FloatArray,
        sampleRate: Int,
        thresholdDb: Double = -18.0,
        ratio: Double = 4.0,
        attackMs: Double = 6.0,
        releaseMs: Double = 120.0,
        makeupDb: Double = 3.5,
        inPlace: Boolean = false,
    ): FloatArray {
        val attackCoeff = Math.exp(-1.0 / (attackMs * sampleRate / 1000.0))
        val releaseCoeff = Math.exp(-1.0 / (releaseMs * sampleRate / 1000.0))
        val out = if (inPlace) samples else FloatArray(samples.size)
        val threshold = 10.0.pow(thresholdDb / 20.0)
        val makeup = 10.0.pow(makeupDb / 20.0)
        val slope = 1.0 / ratio - 1.0
        var env = 0.0
        for (i in samples.indices) {
            val x = samples[i].toDouble()
            val absX = abs(x)
            val coeff = if (absX > env) attackCoeff else releaseCoeff
            env = coeff * env + (1 - coeff) * absX
            val gain = if (env <= threshold) makeup else makeup * (env / threshold).pow(slope)
            out[i] = (x * gain).toFloat()
        }
        return out
    }

    /** Analog soft clipper: tanh(x*drive)/tanh(drive) for warm pirate-FM grit. */
    fun softClip(
        samples: FloatArray,
        drive: Double = 1.25,
        inPlace: Boolean = false,
    ): FloatArray {
        val norm = tanh(drive)
        val out = if (inPlace) samples else FloatArray(samples.size)
        for (i in samples.indices) out[i] = (tanh(samples[i] * drive) / norm).toFloat()
        return out
    }

    /** Peak brickwall limiter: guarantees |sample| <= 10^(ceilingDb/20). */
    fun limit(
        samples: FloatArray,
        ceilingDb: Double = -1.5,
        inPlace: Boolean = false,
    ): FloatArray {
        val ceiling = 10.0.pow(ceilingDb / 20.0)
        val out = if (inPlace) samples else FloatArray(samples.size)
        for (i in samples.indices) out[i] = samples[i].coerceIn(-ceiling.toFloat(), ceiling.toFloat())
        return out
    }

    /**
     * Active-speech gated RMS loudness normaliser: frames below -45 dBFS are
     * ignored, the rest is scaled to [targetRmsDb], then peak-limited.
     */
    fun normalizeLoudness(
        samples: FloatArray,
        sampleRate: Int,
        targetRmsDb: Double = -14.0,
        ceilingDb: Double = -1.5,
        inPlace: Boolean = false,
    ): FloatArray {
        if (samples.isEmpty()) return samples
        val frameLen = max(1, sampleRate / 50) // 20 ms frames
        var sumSq = 0.0
        var counted = 0
        var start = 0
        while (start < samples.size) {
            val end = minOf(start + frameLen, samples.size)
            var sum = 0.0
            for (i in start until end) sum += samples[i].toDouble() * samples[i]
            val rms = sqrt(sum / (end - start))
            val rmsDb = 20 * ln(max(rms, EPS)) / ln(10.0)
            if (rmsDb > -45.0) {
                sumSq += rms * rms * (end - start)
                counted += end - start
            }
            start = end
        }
        if (counted == 0) return limit(samples, ceilingDb, inPlace)
        val overallRms = sqrt(sumSq / counted)
        val targetRms = 10.0.pow(targetRmsDb / 20.0)
        val gain = (targetRms / max(overallRms, EPS)).toFloat()
        val scaled = if (inPlace) samples else samples.copyOf()
        for (i in scaled.indices) scaled[i] *= gain
        return limit(scaled, ceilingDb, inPlace = true)
    }
}
