package com.cavefm.audio.dsp

import com.cavefm.domain.model.FxPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt

data class StereoAudio(
    val samples: FloatArray,
    val sampleRate: Int,
    val channels: Int,
)

data class SpeakerTurn(
    val speaker: String,
    val text: String,
)

data class SpeakerAudio(
    val speaker: String,
    val samples: FloatArray,
)

/**
 * Broadcast DSP v2 (`UPG-04`, `UPG-05`, `UPG-07`): dynamic 5.5–8 kHz de-esser,
 * 48 kHz stereo mastering with 12 ms mono-compatible Haas ambience for late-night
 * shifts, and 5 ms sample-rate-safe crossfade stitching.
 */
object BroadcastDspV2 {
    private const val HAAS_DELAY_SEC = 0.012

    /** Selective high-band (5.5–8 kHz) dynamic de-esser operating in place. */
    fun deEss(
        buffer: FloatArray,
        sampleRate: Int,
        threshold: Float = 0.08f,
        maxReduction: Float = 0.45f,
    ): FloatArray {
        if (buffer.isEmpty() || sampleRate < 16_000) return buffer
        val hp = BiquadFilter.highPass(sampleRate, min(5_500.0, sampleRate * 0.42))
        val lp = BiquadFilter.lowPass(sampleRate, min(8_000.0, sampleRate * 0.46))
        val attack = exp(-1.0 / (0.002 * sampleRate))
        val release = exp(-1.0 / (0.040 * sampleRate))
        var env = 0.0
        for (i in buffer.indices) {
            val x = buffer[i].toDouble()
            val band = lp.process(hp.process(x))
            val level = abs(band)
            val coeff = if (level > env) attack else release
            env = coeff * env + (1.0 - coeff) * level
            if (env > threshold) {
                val excess = ((env - threshold) / (env + 1e-6)).coerceIn(0.0, 1.0)
                val atten = (excess * maxReduction).toFloat()
                buffer[i] = (x - band * atten).toFloat()
            }
        }
        return buffer
    }

    /** Upmixes and masters mono TTS PCM to 48 kHz stereo with optional 12 ms Haas spread. */
    fun renderStereoMaster(
        mono: FloatArray,
        inputRate: Int,
        preset: FxPreset,
        targetRate: Int = 48_000,
    ): StereoAudio {
        val resampled = resampleFloat(mono, inputRate, targetRate)
        if (preset == FxPreset.LATE_NIGHT_INTIMATE) {
            val delaySamples = (targetRate * HAAS_DELAY_SEC).roundToInt()
            val processed = deEss(resampled.copyOf(), targetRate)
            val peakLimit = 0.84f
            val totalFrames = processed.size + delaySamples
            val interleaved = FloatArray(totalFrames * 2)
            for (i in 0 until totalFrames) {
                val l = if (i < processed.size) processed[i] else 0f
                val r = if (i >= delaySamples && i - delaySamples < processed.size) processed[i - delaySamples] else 0f
                interleaved[i * 2] = l.coerceIn(-peakLimit, peakLimit)
                interleaved[i * 2 + 1] = r.coerceIn(-peakLimit, peakLimit)
            }
            return StereoAudio(interleaved, targetRate, 2)
        }
        val mastered = BroadcastDspChain.master(deEss(resampled, targetRate), targetRate, preset)
        val interleaved = FloatArray(mastered.size * 2)
        for (i in mastered.indices) {
            val s = mastered[i].coerceIn(-0.84f, 0.84f)
            interleaved[i * 2] = s
            interleaved[i * 2 + 1] = s
        }
        return StereoAudio(interleaved, targetRate, 2)
    }

    /** Crossfades [first] into [second] with a raised-cosine overlap, handling rate mismatch and short clips. */
    fun crossfadeStitch(
        first: FloatArray,
        firstRate: Int,
        second: FloatArray,
        secondRate: Int,
        fadeMs: Float = 5f,
    ): FloatArray {
        val alignedSecond = if (firstRate == secondRate) second else resampleFloat(second, secondRate, firstRate)
        if (first.isEmpty()) return alignedSecond.copyOf()
        if (alignedSecond.isEmpty()) return first.copyOf()
        val desiredFade = ((fadeMs / 1000f) * firstRate).roundToInt().coerceAtLeast(1)
        val fade = minOf(desiredFade, first.size / 2, alignedSecond.size / 2).coerceAtLeast(1)
        val out = FloatArray(first.size + alignedSecond.size - fade)
        System.arraycopy(first, 0, out, 0, first.size - fade)
        for (i in 0 until fade) {
            val t = i.toDouble() / fade
            val wOut = (0.5 * (1.0 + cos(PI * t))).toFloat()
            val wIn = 1f - wOut
            out[first.size - fade + i] = first[first.size - fade + i] * wOut + alignedSecond[i] * wIn
        }
        System.arraycopy(alignedSecond, fade, out, first.size, alignedSecond.size - fade)
        return out
    }

    fun resampleFloat(
        samples: FloatArray,
        fromRate: Int,
        toRate: Int,
    ): FloatArray {
        if (fromRate == toRate || samples.isEmpty()) return samples.copyOf()
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outLen = (samples.size / ratio).roundToInt().coerceAtLeast(1)
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = samples[idx]
            val b = if (idx + 1 < samples.size) samples[idx + 1] else a
            a + (b - a) * frac
        }
    }
}

/** True split-channel `CALLER_BIT` parser & DSP assembler (`UPG-04`). */
object CallerBitAssembler {
    fun parseTurns(script: String): List<SpeakerTurn> {
        val turns =
            script
                .lines()
                .mapNotNull { raw ->
                    val line = raw.trim()
                    when {
                        line.startsWith("DJ:", ignoreCase = true) -> SpeakerTurn("DJ", line.substringAfter(':').trim())
                        line.startsWith("CALLER:", ignoreCase = true) -> SpeakerTurn("CALLER", line.substringAfter(':').trim())
                        else -> null
                    }
                }.filter { it.text.isNotBlank() }
        val hasDj = turns.any { it.speaker == "DJ" }
        val hasCaller = turns.any { it.speaker == "CALLER" }
        return if (hasDj && hasCaller) turns else emptyList()
    }

    fun assembleTurns(
        turns: List<SpeakerAudio>,
        sampleRate: Int,
        djPreset: FxPreset,
    ): FloatArray {
        if (turns.isEmpty()) return FloatArray(0)
        val pause = FloatArray((0.18 * sampleRate).roundToInt())
        val hangup = ProceduralSfxSynth.generateStaticClick(sampleRate, seed = 91).copyOf((0.09 * sampleRate).roundToInt())
        var combined = FloatArray(0)
        var callerSpoke = false
        for (turn in turns) {
            val preset = if (turn.speaker == "CALLER") FxPreset.TELEPHONE_CALLER else djPreset
            val processed = BroadcastDspChain.process(turn.samples, sampleRate, preset)
            if (turn.speaker == "CALLER") callerSpoke = true
            combined =
                if (combined.isEmpty()) {
                    processed
                } else {
                    BroadcastDspV2.crossfadeStitch(combined + pause, sampleRate, processed, sampleRate, fadeMs = 5f)
                }
        }
        if (callerSpoke) {
            combined = BroadcastDspV2.crossfadeStitch(combined, sampleRate, hangup, sampleRate, fadeMs = 5f)
        }
        return DynamicsProcessor.limit(combined, inPlace = true)
    }
}
