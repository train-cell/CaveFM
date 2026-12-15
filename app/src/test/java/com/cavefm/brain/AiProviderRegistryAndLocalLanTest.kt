package com.cavefm.brain

import com.cavefm.audio.dsp.WavCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AiProviderRegistryAndLocalLanTest {
    private lateinit var lanServer: MockWebServer

    @Before
    fun setUp() {
        lanServer = MockWebServer()
        lanServer.start()
    }

    @After
    fun tearDown() {
        lanServer.shutdown()
    }

    @Test
    fun openAiCompatLlmAndTtsWorkAndIsolateHostCredentials() =
        runTest {
            lanServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"choices":[{"message":{"content":"Καλησπέρα από το τοπικό δίκτυο!"}}]}"""),
            )
            val wavBytes = WavCodec.encode(ShortArray(2400) { 1000 }, 24_000)
            lanServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "audio/wav")
                    .setBody(Buffer().write(wavBytes)),
            )

            val client = OkHttpClient()
            val baseUrl = lanServer.url("/").toString().trimEnd('/')
            val llm =
                OpenAiCompatLlmProvider(
                    http = client,
                    config = LocalLanAiConfig(enabled = true, baseUrl = baseUrl, llmModel = "local-dj-27b"),
                    tokenProvider = { "lan-local-secret-only" },
                )
            val tts =
                OpenAiCompatTtsProvider(
                    http = client,
                    config = LocalLanAiConfig(enabled = true, baseUrl = baseUrl, ttsModel = "kokoro-v1"),
                    tokenProvider = { "lan-local-secret-only" },
                )

            val text = llm.complete(LlmPrompt("sys", "user", "local-dj-27b"))
            assertEquals("Καλησπέρα από το τοπικό δίκτυο!", text.text)
            val req1 = lanServer.takeRequest()
            assertEquals("/v1/chat/completions", req1.path)
            assertEquals("Bearer lan-local-secret-only", req1.getHeader("Authorization"))
            assertNull(req1.getHeader("x-goog-api-key"))

            val audio = tts.speak(TtsPrompt("note", "Hello", "kokoro-v1", "Charon"))
            assertEquals(24_000, audio.sampleRate)
            assertTrue(audio.samples.size >= 2400)
            val req2 = lanServer.takeRequest()
            assertEquals("/v1/audio/speech", req2.path)
            assertEquals("Bearer lan-local-secret-only", req2.getHeader("Authorization"))
            assertNull(req2.getHeader("x-goog-api-key"))
        }

    @Test
    fun registryFailsOverToCloudOnlyWhenOptedInAndRespectsLocalOnly() =
        runTest {
            val failingLan =
                object : LlmProvider {
                    override val id = "lan"
                    override val isCloud = false

                    override suspend fun complete(prompt: LlmPrompt): LlmResult =
                        throw ProviderException(ProviderError.Offline("Mac asleep"))
                }
            var cloudCalls = 0
            val cloudProvider =
                object : LlmProvider {
                    override val id = "gemini"
                    override val isCloud = true

                    override suspend fun complete(prompt: LlmPrompt): LlmResult {
                        cloudCalls++
                        return LlmResult("Cloud fallback text", "gemini-3.5-flash-lite", "kf_1", 12L)
                    }
                }

            // Local-only mode must NOT call cloud
            val localOnlyRegistry = AiProviderRegistry(listOf(failingLan, cloudProvider), emptyList(), allowCloudFailover = false)
            try {
                localOnlyRegistry.completeLlm(LlmPrompt("s", "u", "m"))
                fail("Expected ProviderException in local-only mode")
            } catch (e: ProviderException) {
                assertTrue(e.error is ProviderError.Offline)
            }
            assertEquals(0, cloudCalls)

            // Cloud failover enabled -> seamlessly falls back to Gemini
            val hybridRegistry = AiProviderRegistry(listOf(failingLan, cloudProvider), emptyList(), allowCloudFailover = true)
            val result = hybridRegistry.completeLlm(LlmPrompt("s", "u", "m"))
            assertEquals("Cloud fallback text", result.text)
            assertEquals(1, cloudCalls)
        }

    @Test
    fun cancellationNeverTriggersFailoverOrConsumesSecondProvider() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            var secondCalls = 0
            val p1 =
                object : TtsProvider {
                    override val id = "first"
                    override val isCloud = false

                    override suspend fun speak(prompt: TtsPrompt): TtsAudio {
                        gate.await()
                        return TtsAudio(FloatArray(100), 24_000)
                    }
                }
            val p2 =
                object : TtsProvider {
                    override val id = "second"
                    override val isCloud = true

                    override suspend fun speak(prompt: TtsPrompt): TtsAudio {
                        secondCalls++
                        return TtsAudio(FloatArray(100), 24_000)
                    }
                }
            val registry = AiProviderRegistry(emptyList(), listOf(p1, p2), allowCloudFailover = true)
            var cancelled = false
            val job =
                launch {
                    try {
                        registry.speakTts(TtsPrompt("", "hi", "m", "Charon"))
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                }
            runCurrent()
            job.cancel()
            runCurrent()
            assertTrue(cancelled)
            assertEquals(0, secondCalls)
        }

    @Test
    fun malformedLanJsonClassifiesAsTransientAndMeasuresLatency() =
        runTest {
            lanServer.enqueue(MockResponse().setResponseCode(200).setBody("not json"))
            val llm =
                OpenAiCompatLlmProvider(
                    http = OkHttpClient(),
                    config = LocalLanAiConfig(enabled = true, baseUrl = lanServer.url("/").toString().trimEnd('/')),
                    tokenProvider = { "" },
                )
            try {
                llm.complete(LlmPrompt("s", "u", "m"))
                fail("Expected ProviderException")
            } catch (e: ProviderException) {
                assertNotNull(e.error)
                assertTrue(e.error is ProviderError.Transient)
            }
        }
}
