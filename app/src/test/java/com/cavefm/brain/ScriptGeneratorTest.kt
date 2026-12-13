package com.cavefm.brain

import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptGeneratorTest {
    private class FakeLlm(
        private val responses: List<String>,
    ) : LlmGateway {
        var calls = 0

        override suspend fun generate(
            apiKey: String,
            model: String,
            systemInstruction: String,
            userPrompt: String,
        ): String {
            val r = responses[minOf(calls, responses.size - 1)]
            calls++
            return r
        }
    }

    private fun request(twoSpeaker: Boolean = false) =
        ScriptRequest(
            persona = TestFixtures.persona(),
            settings = StationSettings(),
            context =
                BroadcastContext(
                    segment = if (twoSpeaker) SegmentType.CALLER_BIT else SegmentType.TRACK_BRIDGE,
                    shiftId = "night",
                    djName = "Echo",
                    timeLabel = "02:18",
                    weather = "11C",
                    prevTrack = null,
                    nextTrack = null,
                    news = null,
                    shoutout = null,
                ),
            twoSpeaker = twoSpeaker,
        )

    private fun generatorWith(fake: FakeLlm): ScriptGenerator {
        val clock = FakeClock()
        val router = GeminiRouter(listOf(KeySlot("key_0", "AIzaSyTest-0123456789abcdef")), listOf("m1"), listOf("t1"), clock)
        return ScriptGenerator(fake, router, PromptBuilder(), clock)
    }

    @Test
    fun stripsMarkdownFencesAndQuotes() =
        runTest {
            val fake = FakeLlm(listOf("```\n\"Καλημέρα από το υπόγειο.\"```"))
            val out = generatorWith(fake).generate(request())
            assertEquals("Καλημέρα από το υπόγειο.", out.text)
        }

    @Test
    fun stripsHallucinatedTagsButKeepsValidOnes() =
        runTest {
            val fake = FakeLlm(listOf("[sighs] Καλημέρα [gasp] εδώ [chuckles] είναι [loud noise] Cave FM."))
            val out = generatorWith(fake).generate(request())
            assertTrue(out.text.contains("[sighs]"))
            assertTrue(out.text.contains("[chuckles]"))
            assertTrue(!out.text.contains("[gasp]"))
            assertTrue(!out.text.contains("[loud noise]"))
        }

    @Test
    fun trimsOverLengthAtSentenceBoundary() =
        runTest {
            val sentences = (1..12).joinToString(" ") { "Αυτή είναι η πρόταση $it που έχει μερικές λέξεις." }
            val fake = FakeLlm(listOf(sentences))
            val out = generatorWith(fake).generate(request())
            val words = out.text.split(Regex("\\s+")).filter { it.isNotBlank() }
            assertTrue("Too many words: ${words.size}", words.size <= 65)
            assertTrue(out.text.trim().endsWith("."))
        }

    @Test
    fun retriesOnceOnMalformedCallerBit() =
        runTest {
            val fake = FakeLlm(listOf("Μόνο μία γραμμή χωρίς ομιλητή.", "DJ: Γεια σας.\nCALLER: Κώστας εδώ."))
            val out = generatorWith(fake).generate(request(twoSpeaker = true))
            assertEquals(2, fake.calls)
            assertTrue(out.text.contains("DJ:"))
            assertTrue(out.text.contains("CALLER:"))
            assertEquals(1, out.repairs)
        }
}
