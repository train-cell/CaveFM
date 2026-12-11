package com.cavefm.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * RBJ Audio EQ Cookbook biquad, Direct Form II Transposed:
 * `y[n] = b0*x[n] + z1; z1 = b1*x[n] - a1*y[n] + z2; z2 = b2*x[n] - a2*y[n]`.
 * Coefficients are normalised by a0 so a0 == 1.
 */
class BiquadFilter(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun processBuffer(samples: FloatArray) = processInPlace(samples.copyOf())

    fun processInPlace(samples: FloatArray): FloatArray {
        for (i in samples.indices) samples[i] = process(samples[i].toDouble()).toFloat()
        return samples
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        private const val DEFAULT_Q = 0.7071

        /** Clamps cutoff strictly below Nyquist so IIR poles stay inside the unit circle. */
        private fun safeFreq(
            sampleRate: Int,
            freqHz: Double,
        ): Double = freqHz.coerceIn(1.0, sampleRate * 0.45)

        fun highPass(
            sampleRate: Int,
            freqHz: Double,
            q: Double = DEFAULT_Q,
        ): BiquadFilter {
            val w0 = 2 * PI * safeFreq(sampleRate, freqHz) / sampleRate
            val alpha = sin(w0) / (2 * q)
            val cosw = cos(w0)
            val b0 = (1 + cosw) / 2
            val b1 = -(1 + cosw)
            val b2 = (1 + cosw) / 2
            val a0 = 1 + alpha
            val a1 = -2 * cosw
            val a2 = 1 - alpha
            return BiquadFilter(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        fun lowPass(
            sampleRate: Int,
            freqHz: Double,
            q: Double = DEFAULT_Q,
        ): BiquadFilter {
            val w0 = 2 * PI * safeFreq(sampleRate, freqHz) / sampleRate
            val alpha = sin(w0) / (2 * q)
            val cosw = cos(w0)
            val b0 = (1 - cosw) / 2
            val b1 = 1 - cosw
            val b2 = (1 - cosw) / 2
            val a0 = 1 + alpha
            val a1 = -2 * cosw
            val a2 = 1 - alpha
            return BiquadFilter(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        fun peakingEq(
            sampleRate: Int,
            freqHz: Double,
            q: Double,
            gainDb: Double,
        ): BiquadFilter {
            val w0 = 2 * PI * safeFreq(sampleRate, freqHz) / sampleRate
            val alpha = sin(w0) / (2 * q)
            val cosw = cos(w0)
            val a = 10.0.pow(gainDb / 40.0)
            val b0 = 1 + alpha * a
            val b1 = -2 * cosw
            val b2 = 1 - alpha * a
            val a0 = 1 + alpha / a
            val a1 = -2 * cosw
            val a2 = 1 - alpha / a
            return BiquadFilter(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}
