package com.cavefm.brain

import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptGeneratorTest {
    @Test fun repeatedOpeningGetsOneNewTake() =
        runTest {
            val req = request()
            val recent = "Το τελευταίο λεωφορείο πέρασε πριν από λίγο"
            val ctx = req.context.copy(avoidHistory = listOf(AvoidEntry("01:10", recent, "track_bridge")))
            val fake =
                FakeLlm(listOf("[laughs] ΤΟ ΤΕΛΕΥΤΑΙΟ λεωφορείο, πέρασε πριν από λίγο.", "Ο ντελιβεράς βρήκε επιτέλους το στούντιο."))
            val result = generatorWith(fake).generate(req.copy(context = ctx))
            assertEquals(1, result.repairs)
            assertTrue(result.text.startsWith("Ο ντελιβεράς"))
        }

    @Test fun trimmingKeepsSpeakerBoundariesAndOpeningSentences() {
        val g = generatorWith(FakeLlm(emptyList()))
        val dialogue = "DJ: Ρε συ!\nCALLER: Πες μου.\nDJ: Άστο καλύτερα για αύριο."
        assertEquals("DJ: Ρε συ!\nCALLER: Πες μου.", g.trimOverLength(dialogue, 7))
    }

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
    fun stripsMarkdownFencesLanguageTagsAndQuotes() =
        runTest {
            val fake = FakeLlm(listOf("```text\n\"Καλημέρα από το υπόγειο.\"\n```"))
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
            assertFalse(out.text.contains("[gasp]"))
            assertFalse(out.text.contains("[loud noise]"))
        }

    @Test
    fun trimsOverLengthAtSentenceBoundaryWithoutExtraLlmCall() =
        runTest {
            val sentences = (1..12).joinToString(" ") { "Αυτή είναι η πρόταση $it που έχει μερικές λέξεις." }
            val fake = FakeLlm(listOf(sentences))
            val out = generatorWith(fake).generate(request())
            val words = out.text.split(Regex("\\s+")).filter { it.isNotBlank() }
            assertEquals(1, fake.calls)
            assertTrue("Too many words: ${words.size}", words.size <= 65)
            assertTrue(out.text.trim().endsWith("."))
        }

    @Test
    fun retriesOnceOnMalformedCallerBitAndDegradesSafelyIfStillMalformed() =
        runTest {
            val fakeOk = FakeLlm(listOf("Μόνο μία γραμμή χωρίς ομιλητή.", "DJ: Γεια σας.\nCALLER: Κώστας εδώ."))
            val outOk = generatorWith(fakeOk).generate(request(twoSpeaker = true))
            assertEquals(2, fakeOk.calls)
            assertTrue(outOk.effectiveTwoSpeaker)
            assertEquals(1, outOk.repairs)

            val fakeDegrade = FakeLlm(listOf("Μία γραμμή.", "Πάλι χωρίς ομιλητές."))
            val outDegrade = generatorWith(fakeDegrade).generate(request(twoSpeaker = true))
            assertEquals(2, fakeDegrade.calls)
            assertFalse("Must degrade to single speaker when CALLER: stays missing", outDegrade.effectiveTwoSpeaker)
        }

    @Test
    fun emptyLlmOutputRetriesOnceAndThrowsTypedException() =
        runTest {
            val fake = FakeLlm(listOf("   ", "\n  "))
            val res = runCatching { generatorWith(fake).generate(request()) }
            assertEquals(2, fake.calls)
            assertTrue(res.exceptionOrNull() is ScriptGenerationException)
        }

    @Test
    fun failsOverAcrossMultipleKeysAndModelsOn503AndTimeout() =
        runTest {
            val clock = FakeClock()
            val router =
                GeminiRouter(
                    keys = listOf(KeySlot("k0", "AIzaKey00000000000000000000"), KeySlot("k1", "AIzaKey11111111111111111111")),
                    llmModels = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-4-hydrogen"),
                    ttsModels = listOf("gemini-3.8-flash-tts"),
                    clock = clock,
                )
            var calls = 0
            val flakyLlm =
                object : LlmGateway {
                    override suspend fun generate(
                        apiKey: String,
                        model: String,
                        systemInstruction: String,
                        userPrompt: String,
                    ): String {
                        calls++
                        if (calls <= 4) throw GeminiHttpError(503, "overloaded")
                        return "Καλησπέρα από το υπόγειο, επιτέλους πέρασε το σήμα."
                    }
                }
            val gen = ScriptGenerator(flakyLlm, router, PromptBuilder(), clock)
            val out = gen.generate(request())
            assertEquals(5, calls)
            assertEquals("gemini-4-hydrogen", out.llmModel)
        }

    @Test
    fun timeoutImmediatelySkipsToNextModelWithoutPingPongAndRethrowsCancellation() =
        runTest {
            val clock = FakeClock()
            val router =
                GeminiRouter(
                    keys = listOf(KeySlot("k0", "AIzaKey00000000000000000000"), KeySlot("k1", "AIzaKey11111111111111111111")),
                    llmModels = listOf("slow-a", "slow-b", "fast-c"),
                    ttsModels = listOf("t1"),
                    clock = clock,
                )
            val seen = mutableListOf<String>()
            val llm =
                object : LlmGateway {
                    override suspend fun generate(
                        apiKey: String,
                        model: String,
                        systemInstruction: String,
                        userPrompt: String,
                    ): String {
                        seen += model
                        clock.advanceBy(40_000L) // exceeds 30s SERVER_COOLDOWN_MS to prove no ping-pong!
                        if (model != "fast-c") throw java.net.SocketTimeoutException("timeout")
                        return "Γρήγορη απάντηση από το υπόγειο της Αθήνας."
                    }
                }
            val out = ScriptGenerator(llm, router, PromptBuilder(), clock).generate(request())
            assertEquals("fast-c", out.llmModel)
            assertEquals(listOf("slow-a", "slow-b", "fast-c"), seen)

            val cancellingLlm =
                object : LlmGateway {
                    override suspend fun generate(
                        apiKey: String,
                        model: String,
                        systemInstruction: String,
                        userPrompt: String,
                    ): String = throw kotlinx.coroutines.CancellationException("cancelled")
                }
            val ex = runCatching { ScriptGenerator(cancellingLlm, router, PromptBuilder(), clock).generate(request()) }.exceptionOrNull()
            assertTrue(ex is kotlinx.coroutines.CancellationException)
        }
}
