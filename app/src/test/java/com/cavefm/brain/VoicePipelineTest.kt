package com.cavefm.brain

import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class VoicePipelineTest {
    @Test fun localFailureCannotEscapeToCloudAndBudgetCoversEveryAttempt() =
        runBlocking {
            val clock = FakeClock()
            var calls = 0
            val cloud =
                object : TtsGateway {
                    override suspend fun synthesize(
                        apiKey: String,
                        model: String,
                        directorNote: String,
                        script: String,
                        voiceName: String,
                        callerVoice: String?,
                    ): TtsAudio {
                        calls++
                        return TtsAudio(floatArrayOf(0f), 24000)
                    }
                }
            val router = GeminiRouter(listOf(KeySlot("id", "test")), listOf("llm"), listOf("speech"), clock)
            val pipeline =
                VoicePipeline(cloud, {
                    router
                }, {
                    AiProviderRegistry(
                        emptyList(),
                        emptyList(),
                    )
                }, clock, SynthesisBudget(FakeKeyValueStore(), clock, ZoneId.of("UTC"), 1, 0))
            val local = LocalLanAiConfig(enabled = true, ttsEnabled = true, localOnly = true)

            suspend fun request(config: LocalLanAiConfig) = pipeline.render(config, TtsPrompt("", "hello"), SynthesisPurpose.BATCH)
            assertTrue(runCatching { request(local) }.isFailure)
            assertTrue(runCatching { request(local.copy(localOnly = false, cloudFailoverEnabled = false)) }.isFailure)
            assertEquals(0, calls)
            request(local.copy(localOnly = false))
            assertTrue(runCatching { request(LocalLanAiConfig()) }.isFailure)
            assertEquals(1, calls)
        }
}
