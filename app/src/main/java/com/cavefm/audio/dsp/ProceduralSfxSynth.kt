package com.cavefm.audio.dsp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Pure-Kotlin procedural SFX: zero external media, deterministic per seed. */
object ProceduralSfxSynth {
    /** 0.28 s pink-noise static click, band-passed 600-5500 Hz, fast exp envelope. */
    fun generateStaticClick(
        sampleRate: Int,
        seed: Long = 42,
    ): FloatArray {
        val n = (0.28 * sampleRate).toInt()
        val rnd = Random(seed)
        val out = FloatArray(n)
        // Paul Kellet pink noise filter.
        var b0 = 0.0
        var b1 = 0.0
        var b2 = 0.0
        var b3 = 0.0
        var b4 = 0.0
        var b5 = 0.0
        var b6 = 0.0
        val hp = BiquadFilter.highPass(sampleRate, 600.0)
        val lp = BiquadFilter.lowPass(sampleRate, 5500.0)
        for (i in 0 until n) {
            val white = rnd.nextDouble() * 2 - 1
            b0 = 0.99886 * b0 + white * 0.0555179
            b1 = 0.99332 * b1 + white * 0.0750759
            b2 = 0.96900 * b2 + white * 0.1538520
            b3 = 0.86650 * b3 + white * 0.3104856
            b4 = 0.55000 * b4 + white * 0.5329522
            b5 = -0.7616 * b5 - white * 0.0168980
            val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362) * 0.11
            b6 = white * 0.115926
            val t = i.toDouble() / sampleRate
            val envelope = exp(-t * 18.0)
            out[i] = (lp.process(hp.process(pink)) * envelope * 3.0).toFloat()
        }
        return out
    }

    /** 0.55 s FM dial sweep with noise texture. */
    fun generateTuningSweep(
        sampleRate: Int,
        seed: Long = 7,
    ): FloatArray {
        val n = (0.55 * sampleRate).toInt()
        val rnd = Random(seed)
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val progress = t / 0.55
            val freq = 380.0 + 2400.0 * sin(PI * progress) // dial sweep up and back
            phase += 2 * PI * freq / sampleRate
            val noise = (rnd.nextDouble() * 2 - 1) * 0.15
            val envelope = sin(PI * progress) // fade in/out
            out[i] = ((sin(phase) * 0.6 + noise) * envelope).toFloat()
        }
        return out
    }

    /** 0.80 s exponential sine pitch drop 90 Hz -> 32 Hz with smooth tail. */
    fun generateSubDrop(sampleRate: Int): FloatArray {
        val n = (0.80 * sampleRate).toInt()
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val freq = 32.0 + (90.0 - 32.0) * exp(-t * 4.0)
            phase += 2 * PI * freq / sampleRate
            val envelope = exp(-t * 2.2) * sin(PI * (t / 0.80).coerceAtMost(1.0))
            out[i] = (sin(phase) * envelope).toFloat()
        }
        return out
    }
}
