package com.cavefm.radio

import com.cavefm.brain.TtsAudio
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.FxPreset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioToolsTest {
    @Test
    fun hourRehearsalIsDeterministicWithSeedAndProducesExplanationsWithoutSideEffects() {
        val personas = DefaultStationBible.defaultPersonas
        val durations = List(18) { 210 }
        val run1 = HourRehearsalSimulator.simulateHour(6, durations, personas, FormatClockConfig(), pendingShoutouts = 1, seed = 42L)
        val run2 = HourRehearsalSimulator.simulateHour(6, durations, personas, FormatClockConfig(), pendingShoutouts = 1, seed = 42L)
        assertEquals(run1, run2)
        assertTrue(run1.isNotEmpty())
        assertTrue(run1.all { it.explanation.isNotBlank() })
        assertTrue(run1.any { it.segment == com.cavefm.domain.model.SegmentType.LISTENER_SHOUTOUT })
    }

    @Test
    fun abAuditionReusesDryPcmAcrossFxSwitchesWithZeroExtraTtsCalls() =
        runTest {
            val cache = AbAuditionCache { _, _ -> TtsAudio(FloatArray(4800) { 0.3f }, 24_000) }
            val a = cache.renderPreset("Same line", "Charon", FxPreset.FM_BROADCAST)
            val b = cache.renderPreset("Same line", "Charon", FxPreset.PIRATE_GRITTY)
            val c = cache.renderPreset("Same line", "Charon", FxPreset.LATE_NIGHT_INTIMATE)
            assertEquals(1, cache.ttsCallCount)
            assertFalse(a.samples.contentEquals(b.samples))
            assertTrue(c.samples.isNotEmpty())
        }

    @Test
    fun draftPersonaAppliesOnNextCycleAndPipelineStepperFencesStaleBreakId() {
        val original = DefaultStationBible.defaultPersonas.first()
        val gate = DraftPersonaGate(original)
        val edited = original.copy(voiceName = "Fenrir", fxPreset = FxPreset.PIRATE_GRITTY)

        gate.stageDraft(edited, cueActive = true)
        assertEquals("Charon", gate.active.voiceName)
        assertEquals("Fenrir", gate.pendingDraft?.voiceName)

        val next = gate.onCycleBoundary()
        assertEquals("Fenrir", next.voiceName)
        assertNull(gate.pendingDraft)

        // Pipeline stepper (UI-08): stale breakId cannot overwrite newer active stepper
        val activeStepper = PipelineStepperState(breakId = "brk_new", stage = PipelineStage.VOICE, voiceModel = "gemini-3.8-flash-tts")
        val afterStale = activeStepper.advanceIfCurrent("brk_old") { it.copy(stage = PipelineStage.FAILED, errorReason = "stale") }
        assertEquals(PipelineStage.VOICE, afterStale.stage)
        assertNull(afterStale.errorReason)

        // Prebuilt clips never invent LLM timings
        val prebuilt = PipelineStepperState(breakId = "brk_pre", stage = PipelineStage.PLAY, isPrebuilt = true)
        assertNull(prebuilt.scriptMs)
        assertNull(prebuilt.scriptModel)
    }
}
