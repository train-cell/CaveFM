package com.cavefm.audio.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

data class ProgramQuality(
    val peakDb: Float?,
    val lufs: Float?,
)

/** Mono program meter. Four-phase windowed sinc peak estimate and gated K-weighted loudness.
 * Partial blocks and silence have no integrated loudness.
 */
object ProgramMeter {
    private val phases =
        Array(3) { phase ->
            val taps =
                DoubleArray(24) { i ->
                    val x = i - 11 - (phase + 1) / 4.0
                    sin(PI * x) / (PI * x) * sin(PI * x / 12) / (PI * x / 12)
                }
            val gain = taps.sum()
            DoubleArray(taps.size) { taps[it] / gain }
        }

    fun read(
        pcm: FloatArray,
        rate: Int,
    ): ProgramQuality {
        require(rate >= 8000)
        var peak = 0.0
        val shelf = shelf(rate)
        val hp = BiquadFilter.highPass(rate, 38.13547, .500327)
        val hop = rate / 10
        val bins = DoubleArray(4)
        val blocks = mutableListOf<Double>()
        for (i in pcm.indices) {
            val sample = pcm[i].toDouble()
            peak = maxOf(peak, abs(sample))
            for (taps in phases) {
                var value = 0.0
                for (j in taps.indices) {
                    val index = i + j - 11
                    if (index in pcm.indices)value += pcm[index] * taps[j]
                }
                peak = maxOf(peak, abs(value))
            }
            val k = hp.process(shelf.process(sample))
            val bin = i / hop % 4
            if (i % hop == 0)bins[bin] = 0.0
            bins[bin] += k * k
            if ((i + 1) % hop == 0 && i + 1 >= hop * 4)blocks += bins.sum() / (4 * hop)
        }
        val audible = blocks.filter { it > 10.0.pow((-70 + .691) / 10) }
        val gate = audible.average() / 10
        val gated = audible.filter { it >= gate }.average()
        return ProgramQuality(
            peak
                .takeIf {
                    it > 0
                }?.let { (20 * log10(it)).toFloat() },
            gated.takeIf { it > 0 }?.let { (-.691 + 10 * log10(it)).toFloat() },
        )
    }

    private fun shelf(rate: Int): BiquadFilter {
        val k = tan(PI * 1681.97445 / rate)
        val q = .707175
        val high = 10.0.pow(3.99984 / 20)
        val mid = high.pow(.499667)
        val a = 1 + k / q + k * k
        return BiquadFilter(
            (high + mid * k / q + k * k) / a,
            2 * (k * k - high) / a,
            (high - mid * k / q + k * k) / a,
            2 * (k * k - 1) / a,
            (1 - k / q + k * k) / a,
        )
    }
}
