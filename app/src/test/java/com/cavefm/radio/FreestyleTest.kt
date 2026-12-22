package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.BroadcastContext
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.KeySlot
import com.cavefm.brain.LlmGateway
import com.cavefm.brain.PromptBuilder
import com.cavefm.brain.ScriptGenerator
import com.cavefm.brain.TtsAudio
import com.cavefm.brain.TtsGateway
import com.cavefm.brain.VoicePipeline
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FreestyleTest {
    @get:Rule val folder = TemporaryFolder()
    private val clock = FakeClock()
    private val vex = DefaultStationBible.defaultPersonas.single { it.name == "Vex" }
    private val prompts = mutableListOf<String>()
    private val voices = mutableListOf<String>()
    private var stop = false
    private var offline = false
    private val line = "Το ασανσέρ ζητάει encore. Cave FM."
    private val llm =
        object : LlmGateway {
            override suspend fun generate(
                apiKey: String,
                model: String,
                systemInstruction: String,
                userPrompt: String,
            ): String {
                prompts += systemInstruction + "\n" + userPrompt
                if (stop)throw CancellationException()
                if (offline)error("no provider")
                return line
            }
        }
    private val tts =
        object : TtsGateway {
            override suspend fun synthesize(
                apiKey: String,
                model: String,
                directorNote: String,
                script: String,
                voiceName: String,
                callerVoice: String?,
            ): TtsAudio {
                voices += voiceName
                assertEquals(vex.directorsNote, directorNote)
                return TtsAudio(FloatArray(12000) { kotlin.math.sin(it * .13f) * .2f }, 24000)
            }
        }

    private fun factory(): LiveBreakFactory {
        val root = folder.root
        for (name in listOf("jingles", "skits")) {
            val dir = folder.newFolder(name)
            for (n in 1..2)dir.resolve("clip$n.wav").writeBytes(WavCodec.encode(ShortArray(4000), 24000))
        }
        val router = GeminiRouter(listOf(KeySlot("k", "fake")), listOf("writer"), listOf("voice"), clock)
        return LiveBreakFactory(
            ScriptGenerator(
                llm,
                router,
                PromptBuilder(),
                clock,
            ),
            router,
            GeminiTtsClient(OkHttpClient()),
            root.resolve("breaks"),
            clock,
            prebuiltAssetsRoot = root,
            voices =
                VoicePipeline(tts, {
                    router
                }, { null }, clock),
        )
    }

    private fun request(seg: SegmentType) =
        BreakRequest(seg, false, vex, BroadcastContext(seg, "vex", "Vex", "18:00", "", null, null, null, null), StationSettings())

    @Test fun liveFirstRotatesDirectionAndKeepsVexEvenWithAFullLibrary() =
        runTest {
            val factory = factory()
            for (seg in listOf(SegmentType.PARODY_SKIT, SegmentType.STINGER)) {
                repeat(3) {
                    val clip = factory.produce(request(seg))
                    assertEquals("writer", clip.llmModel)
                    assertEquals(line, clip.transcript)
                    assertEquals("Vex", clip.personaName)
                    assertTrue(clip.durationSec > 0f)
                }
            }
            assertEquals(List(6) { "Puck" }, voices)
            assertEquals(6, prompts.distinct().size)
            assertTrue(prompts.last().contains("LIMIT: 14 words"))
        }

    @Test fun offlineRotatesMatchingAssetsWithoutImmediateRepeat() =
        runTest {
            offline = true
            val f = factory()
            val clips = List(3) { f.produce(request(SegmentType.PARODY_SKIT)) }
            assertTrue(prompts.isNotEmpty())
            assertTrue(clips.all { it.llmModel == "prebuilt" && "/skits/" in it.filePath })
            assertTrue(clips.zipWithNext().all { it.first.filePath != it.second.filePath })
        }

    @Test fun savedFirstAndLocalOnlyNeverCallCloudWhenClipsExist() =
        runTest {
            val f = factory()
            val r = request(SegmentType.STINGER)
            val settings = r.settings
            val only = settings.localLanAi.copy(enabled = true, localOnly = true)
            for (config in listOf(settings.copy(freestyle = false), settings.copy(localLanAi = only))) {
                val clip = f.produce(r.copy(settings = config))
                assertEquals("prebuilt", clip.llmModel)
                assertTrue("/jingles/" in clip.filePath)
            }
            assertTrue(prompts.isEmpty())
            assertTrue(voices.isEmpty())
        }

    @Test fun longSessionDoesNotRepeatPremisesBeforeCompletingTheDeck() =
        runTest {
            val f = factory()
            repeat(17) { f.produce(request(SegmentType.PARODY_SKIT)) }
            val ideas = prompts.map { it.substringAfter("final punchline. ").substringBefore(" Work in ") }
            assertEquals(16, ideas.take(16).distinct().size)
            assertTrue(ideas[15] != ideas[16])
        }

    @Test fun cancelledSkitNeverTurnsIntoAStoredClip() =
        runTest {
            stop = true
            val f = factory()
            val result = runCatching { f.produce(request(SegmentType.PARODY_SKIT)) }
            assertTrue(result.exceptionOrNull() is CancellationException)
        }
}
