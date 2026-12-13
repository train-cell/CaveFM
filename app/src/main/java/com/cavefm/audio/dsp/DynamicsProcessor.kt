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
    ): FloatArray {
        val attackCoeff = Math.exp(-1.0 / (attackMs * sampleRate / 1000.0))
        val releaseCoeff = Math.exp(-1.0 / (releaseMs * sampleRate / 1000.0))
        val out = FloatArray(samples.size)
        var env = 0.0
        for (i in samples.indices) {
            val x = samples[i].toDouble()
            val absX = abs(x)
            val coeff = if (absX > env) attackCoeff else releaseCoeff
            env = coeff * env + (1 - coeff) * absX
            val envDb = 20 * ln(max(env, EPS)) / ln(10.0)
            val gainReductionDb =
                if (envDb > thresholdDb) {
                    (thresholdDb - envDb) * (1.0 - 1.0 / ratio)
                } else {
                    0.0
                }
            val gain = 10.0.pow((gainReductionDb + makeupDb) / 20.0)
            out[i] = (x * gain).toFloat()
        }
        return out
    }

    /** Analog soft clipper: tanh(x*drive)/tanh(drive) for warm pirate-FM grit. */
    fun softClip(
        samples: FloatArray,
        drive: Double = 1.25,
    ): FloatArray {
        val norm = tanh(drive)
        val out = FloatArray(samples.size)
        for (i in samples.indices) out[i] = (tanh(samples[i] * drive) / norm).toFloat()
        return out
    }

    /** Peak brickwall limiter: guarantees |sample| <= 10^(ceilingDb/20). */
    fun limit(
        samples: FloatArray,
        ceilingDb: Double = -1.5,
    ): FloatArray {
        val ceiling = 10.0.pow(ceilingDb / 20.0)
        val out = FloatArray(samples.size)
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
        if (counted == 0) return limit(samples, ceilingDb)
        val overallRms = sqrt(sumSq / counted)
        val targetRms = 10.0.pow(targetRmsDb / 20.0)
        val gain = (targetRms / max(overallRms, EPS)).toFloat()
        val scaled = FloatArray(samples.size) { samples[it] * gain }
        return limit(scaled, ceilingDb)
    }
}
