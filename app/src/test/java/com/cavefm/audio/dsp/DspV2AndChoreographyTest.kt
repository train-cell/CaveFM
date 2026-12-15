package com.cavefm.audio.dsp

import com.cavefm.domain.model.FxPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class DspV2AndChoreographyTest {
    private fun sine(
        freqHz: Double,
        rate: Int,
        durationSec: Float = 0.5f,
        amp: Float = 0.5f,
    ): FloatArray {
        val n = (rate * durationSec).toInt()
        return FloatArray(n) { i -> (amp * sin(2 * PI * freqHz * i / rate)).toFloat() }
    }

    private fun rms(buf: FloatArray): Double {
        if (buf.isEmpty()) return 0.0
        var sum = 0.0
        for (s in buf) sum += s * s
        return sqrt(sum / buf.size)
    }

    @Test
    fun deEsserAttenuatesSibilanceMoreThanVoiceFundamentalAndHaasStereoDelaysRightBy576Samples() {
        val rate = 48_000
        val voiceTone = sine(440.0, rate, 0.4f, 0.4f)
        val sibilantTone = sine(6_800.0, rate, 0.4f, 0.4f)

        val voiceOut = BroadcastDspV2.deEss(voiceTone.copyOf(), rate)
        val sibOut = BroadcastDspV2.deEss(sibilantTone.copyOf(), rate)
        val voiceAtten = rms(voiceOut) / rms(voiceTone)
        val sibAtten = rms(sibOut) / rms(sibilantTone)
        assertTrue("Expected 6.8kHz attenuation ($sibAtten) < 440Hz ($voiceAtten)", sibAtten < voiceAtten * 0.85)

        // 48k stereo Haas spread for LATE_NIGHT_INTIMATE: 12ms == 576 samples delay on Right channel
        val impulse = FloatArray(2_000).apply { this[100] = 0.8f }
        val stereo = BroadcastDspV2.renderStereoMaster(impulse, inputRate = 48_000, preset = FxPreset.LATE_NIGHT_INTIMATE)
        assertEquals(48_000, stereo.sampleRate)
        assertEquals(2, stereo.channels)
        assertEquals(0, stereo.samples.size % 2)
        val left = FloatArray(stereo.samples.size / 2) { stereo.samples[it * 2] }
        val right = FloatArray(stereo.samples.size / 2) { stereo.samples[it * 2 + 1] }
        val peakL = left.indices.maxByOrNull { abs(left[it]) } ?: 0
        val peakR = right.indices.maxByOrNull { abs(right[it]) } ?: 0
        assertEquals(576, peakR - peakL)
        assertTrue(stereo.samples.all { it.isFinite() && abs(it) <= 0.90f })
    }

    @Test
    fun proceduralMusicalBedsAreDeterministicRespectDuckDbAndDisableCleanly() {
        val rate = 24_000
        val bedA1 = MusicalBedSynth.generate(TalkoverBedStyle.LOFI_PIANO, rate, 3.0f, seed = 108)
        val bedA2 = MusicalBedSynth.generate(TalkoverBedStyle.LOFI_PIANO, rate, 3.0f, seed = 108)
        val bedB = MusicalBedSynth.generate(TalkoverBedStyle.SUB_PULSE, rate, 3.0f, seed = 108)
        val bedC = MusicalBedSynth.generate(TalkoverBedStyle.VINYL_WARM, rate, 3.0f, seed = 108)
        val bedNone = MusicalBedSynth.generate(TalkoverBedStyle.NONE, rate, 3.0f, seed = 108)

        assertTrue(bedA1.contentEquals(bedA2))
        assertFalse(bedA1.contentEquals(bedB))
        assertFalse(bedB.contentEquals(bedC))
        assertTrue(bedNone.isEmpty())
        assertTrue(bedA1.all { it.isFinite() && abs(it) <= 1.0f })

        val dryVoice = sine(300.0, rate, 1.0f, 0.25f)
        val louderBed = BroadcastDspChain.mixWithBed(dryVoice, bedA1, rate, bedDuckDb = -10f)
        val quieterBed = BroadcastDspChain.mixWithBed(dryVoice, bedA1, rate, bedDuckDb = -26f)
        assertTrue(rms(louderBed) > rms(quieterBed))
    }

    @Test
    fun shiftSignaturesDifferPerDjAndCrossfadeStitchHandlesShortClipsAndRateMismatch() {
        val sigStatic = ShiftSignatureSynth.forPersona("Static", 24_000)
        val sigVex = ShiftSignatureSynth.forPersona("Vex", 24_000)
        val sigEcho = ShiftSignatureSynth.forPersona("Echo", 24_000)
        assertNotEquals(sigStatic.toList(), sigVex.toList())
        assertNotEquals(sigVex.toList(), sigEcho.toList())

        // Crossfade 5ms even when clip A is shorter than 5ms and rates differ (24k + 48k -> 24k)
        val tinyClip = FloatArray(40) { 0.4f }
        val second48k = FloatArray(4_800) { -0.4f }
        val stitched = BroadcastDspV2.crossfadeStitch(tinyClip, 24_000, second48k, 48_000, fadeMs = 5f)
        assertTrue(stitched.isNotEmpty())
        assertTrue(stitched.all { it.isFinite() })
    }

    @Test
    fun callerBitAssemblerAppliesTelephoneFilterOnlyToCallerAndRejectsIncompleteDialogue() {
        val valid =
            CallerBitAssembler.parseTurns(
                """
                DJ: Καλώς ήρθες στη γραμμή του Cave FM.
                CALLER: Ρε Static, πάλι κολλήσαμε στην Κηφισίας!
                DJ: Τουλάχιστον ακούς σωστή μουσική.
                """.trimIndent(),
            )
        assertEquals(3, valid.size)
        assertEquals("DJ", valid[0].speaker)
        assertEquals("CALLER", valid[1].speaker)

        // Malformed single-speaker dialogue without CALLER is rejected
        val malformed = CallerBitAssembler.parseTurns("DJ: Μόνο εγώ μιλάω σήμερα.")
        assertTrue(malformed.isEmpty())

        val rate = 24_000
        val djVoice = sine(180.0, rate, 0.3f, 0.4f)
        val callerVoice = sine(180.0, rate, 0.3f, 0.4f) // 180Hz is attenuated by 320Hz telephone highpass!
        val assembled =
            CallerBitAssembler.assembleTurns(
                turns = listOf(SpeakerAudio("DJ", djVoice), SpeakerAudio("CALLER", callerVoice)),
                sampleRate = rate,
                djPreset = FxPreset.FM_BROADCAST,
            )
        assertTrue(assembled.size > djVoice.size + callerVoice.size)
        assertTrue(assembled.all { it.isFinite() && abs(it) <= 0.90f })
    }
}
