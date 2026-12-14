package com.cavefm.brain

import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.TestFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {
    private val prompts = PromptBuilder()
    private val settings = StationSettings()
    private val persona = TestFixtures.persona()

    @Test
    fun compressedRingBufferStaysUnderBudget() {
        val raw = (1..10).map { "Segment $it with a fairly long spoken transcript that goes on and on." }
        val times = (1..10).map { "0$it:00" }
        val topics = (1..10).map { "topic$it" }
        val compressed = prompts.compressHistory(raw, times, topics)
        assertEquals(10, compressed.size)
        val block = compressed.joinToString("\n") { "- ${it.timeLabel} | \"${it.firstWords}\" | topic:${it.topic}" }
        assertTrue("Ring buffer block too large: ${block.length}", block.length < 700)
        // Each line keeps only the first 7 words.
        assertTrue(compressed.all { it.firstWords.split(" ").size <= 7 })
    }

    @Test
    fun languageInstructionsSwitchAccurately() {
        val el = prompts.systemInstruction(settings.copy(language = LanguageMode.EL), persona, SegmentType.TRACK_BRIDGE, false)
        val en = prompts.systemInstruction(settings.copy(language = LanguageMode.EN), persona, SegmentType.TRACK_BRIDGE, false)
        val bi = prompts.systemInstruction(settings.copy(language = LanguageMode.BILINGUAL), persona, SegmentType.TRACK_BRIDGE, false)
        assertTrue(el.contains("Greek"))
        assertTrue(en.contains("English"))
        assertTrue(bi.contains("Greek and English"))
    }

    @Test
    fun pendingShoutoutOverridesNormalTopic() {
        val ctx =
            BroadcastContext(
                segment = SegmentType.LISTENER_SHOUTOUT,
                shiftId = "night",
                djName = "Echo",
                timeLabel = "02:18",
                weather = "11C",
                prevTrack = null,
                nextTrack = null,
                news = null,
                shoutout = "Γεια σε όλους από Περιστέρι!",
            )
        val user = prompts.userContext(ctx, 65)
        assertTrue(user.contains("SHOUTOUT: Γεια σε όλους από Περιστέρι!"))
        assertTrue(user.contains("SEG: listener_shoutout"))
    }

    @Test
    fun callerBitMandatesSpeakerLines() {
        val sys = prompts.systemInstruction(settings, persona, SegmentType.CALLER_BIT, twoSpeaker = true)
        assertTrue(sys.contains("DJ:"))
        assertTrue(sys.contains("CALLER:"))
    }

    @Test
    fun systemInstructionIsDeterministicForPrefixCache() {
        val a = prompts.systemInstruction(settings, persona, SegmentType.STINGER, false)
        val b = prompts.systemInstruction(settings, persona, SegmentType.STINGER, false)
        assertEquals(a, b)
        assertTrue(a.contains("Cave FM 108.8"))
        assertTrue(a.contains("Static"))
        assertTrue(a.contains(FxPreset.FM_BROADCAST.name) || a.contains("underground", ignoreCase = true))
    }

    @Test
    fun highEdginessActivatesCausticSatireWithoutHateSpeech() {
        val sharp = prompts.systemInstruction(settings.copy(edginess = 9), persona, SegmentType.TRACK_BRIDGE, false)
        val mild = prompts.systemInstruction(settings.copy(edginess = 3), persona, SegmentType.TRACK_BRIDGE, false)
        assertTrue(sharp.contains("caustic", ignoreCase = true))
        assertTrue(sharp.contains("zero hate speech", ignoreCase = true))
        assertTrue(!mild.contains("caustic", ignoreCase = true))
    }

    @Test
    fun customStationAndPersonaSystemPromptsAreInjectedIntoLiveGeneration() {
        val custom =
            prompts.systemInstruction(
                settings.copy(customSystemPrompt = "Κράξε την κίνηση στον Κηφισό και τους crypto bros."),
                persona.copy(styleRules = "Μίλα σαν παλιός πειρατής στα FM των Εξαρχείων."),
                SegmentType.TRACK_BRIDGE,
                false,
            )
        assertTrue(custom.contains("Station custom system prompt: Κράξε την κίνηση στον Κηφισό"))
        assertTrue(custom.contains("DJ system prompt: Μίλα σαν παλιός πειρατής στα FM των Εξαρχείων."))
    }
}
