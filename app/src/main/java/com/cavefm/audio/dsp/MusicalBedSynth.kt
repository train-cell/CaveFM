package com.cavefm.audio.dsp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class TalkoverBedStyle { NONE, LOFI_PIANO, SUB_PULSE, VINYL_WARM }

/**
 * Pure-Kotlin procedural musical talkover beds (`UPG-06`) — 3 deterministic
 * zero-dependency moods with gentle edge fades and broadcast-safe headroom.
 */
object MusicalBedSynth {
    fun generate(
        style: TalkoverBedStyle,
        sampleRate: Int,
        durationSec: Float = 8.0f,
        seed: Long = 108L,
    ): FloatArray {
        if (style == TalkoverBedStyle.NONE || durationSec <= 0f) return FloatArray(0)
        val n = (sampleRate * durationSec).toInt().coerceAtLeast(sampleRate / 4)
        val out = FloatArray(n)
        val rnd = Random(seed)
        when (style) {
            TalkoverBedStyle.LOFI_PIANO -> synthLofiPiano(out, sampleRate, rnd)
            TalkoverBedStyle.SUB_PULSE -> synthSubPulse(out, sampleRate)
            TalkoverBedStyle.VINYL_WARM -> synthVinylWarm(out, sampleRate, rnd)
            TalkoverBedStyle.NONE -> return FloatArray(0)
        }
        applyEdgeFades(out, sampleRate)
        return DynamicsProcessor.limit(out, inPlace = true)
    }

    private fun synthLofiPiano(
        out: FloatArray,
        rate: Int,
        rnd: Random,
    ) {
        val chords =
            listOf(
                doubleArrayOf(220.0, 261.63, 329.63, 392.0),
                doubleArrayOf(174.61, 220.0, 261.63, 329.63),
            )
        val lp = BiquadFilter.lowPass(rate, 1_400.0)
        val beatSamples = (rate * 2.0).toInt().coerceAtLeast(1)
        for (i in out.indices) {
            val t = i.toDouble() / rate
            val chord = chords[(i / beatSamples) % chords.size]
            val localT = (i % beatSamples).toDouble() / rate
            val env = exp(-localT * 0.9)
            var sum = 0.0
            for (f in chord) sum += sin(2 * PI * f * t)
            val crackle = if (rnd.nextDouble() < 0.0008) (rnd.nextDouble() * 2 - 1) * 0.08 else 0.0
            out[i] = lp.process(sum * 0.045 * env + crackle).toFloat()
        }
    }

    private fun synthSubPulse(
        out: FloatArray,
        rate: Int,
    ) {
        val lp = BiquadFilter.lowPass(rate, 260.0)
        for (i in out.indices) {
            val t = i.toDouble() / rate
            val pulse = 0.5 + 0.5 * sin(2 * PI * 1.6 * t)
            val sub = sin(2 * PI * 55.0 * t) * 0.14 + sin(2 * PI * 110.0 * t) * 0.05
            out[i] = lp.process(sub * pulse).toFloat()
        }
    }

    private fun synthVinylWarm(
        out: FloatArray,
        rate: Int,
        rnd: Random,
    ) {
        val lp = BiquadFilter.lowPass(rate, 1_800.0)
        val hp = BiquadFilter.highPass(rate, 120.0)
        for (i in out.indices) {
            val t = i.toDouble() / rate
            val pad = (sin(2 * PI * 146.83 * t) + sin(2 * PI * 220.0 * t) * 0.7) * 0.06
            val hiss = (rnd.nextDouble() * 2 - 1) * 0.015
            val pop = if (rnd.nextDouble() < 0.0012) (rnd.nextDouble() * 2 - 1) * 0.12 else 0.0
            out[i] = hp.process(lp.process(pad + hiss + pop)).toFloat()
        }
    }

    private fun applyEdgeFades(
        buf: FloatArray,
        rate: Int,
    ) {
        val fade = (rate * 0.08).toInt().coerceAtMost(buf.size / 3)
        for (i in 0 until fade) {
            val g = i.toFloat() / fade
            buf[i] *= g
            buf[buf.lastIndex - i] *= g
        }
    }
}

/**
 * Per-DJ shift audio signature (`UPG-07` / `A18`): three rhythmic & timbral
 * variations of the same CaveFM 3-note motif so listeners recognize who took
 * the console without looking at the screen.
 */
object ShiftSignatureSynth {
    fun forPersona(
        personaName: String,
        sampleRate: Int,
    ): FloatArray {
        val key = personaName.trim().lowercase()
        val (baseFreq, stepSec, brightness) =
            when {
                "static" in key -> Triple(329.63, 0.12, 0.35)
                "vex" in key -> Triple(261.63, 0.10, 0.55)
                "echo" in key -> Triple(196.00, 0.18, 0.18)
                else -> Triple(220.0 + (key.hashCode() and 0x7F), 0.14, 0.30)
            }
        val ratios = doubleArrayOf(1.0, 1.25, 1.5)
        val noteSamples = (sampleRate * stepSec).toInt().coerceAtLeast(1)
        val out = FloatArray(noteSamples * ratios.size)
        for (idx in ratios.indices) {
            val f = baseFreq * ratios[idx]
            for (i in 0 until noteSamples) {
                val t = i.toDouble() / sampleRate
                val env = sin(PI * i.toDouble() / noteSamples) * exp(-t * 4.5)
                val tone = sin(2 * PI * f * t) + brightness * sin(2 * PI * f * 2 * t)
                out[idx * noteSamples + i] = (tone * env * 0.28).toFloat()
            }
        }
        return DynamicsProcessor.limit(out, inPlace = true)
    }
}
