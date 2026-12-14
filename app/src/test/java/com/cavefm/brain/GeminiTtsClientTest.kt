package com.cavefm.brain

import com.cavefm.audio.dsp.WavCodec
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

class GeminiTtsClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: GeminiTtsClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = GeminiTtsClient(OkHttpClient(), server.url("/v1beta").toString())
    }

    @After
    fun tearDown() = server.shutdown()

    private fun l16Response(
        samples: ShortArray,
        rate: Int = 24000,
    ): String {
        val bytes = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, s ->
            bytes[i * 2] = (s.toInt() and 0xFF).toByte()
            bytes[i * 2 + 1] = (s.toInt() shr 8).toByte()
        }
        val b64 = Base64.getEncoder().encodeToString(bytes)
        return """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=$rate","data":"$b64"}}]}}]}"""
    }

    private fun enqueue(body: String) = server.enqueue(MockResponse().setResponseCode(200).setBody(body))

    @Test
    fun singleSpeakerPayloadUsesHeaderOnlyAuth() =
        runTest {
            enqueue(l16Response(shortArrayOf(0, 1000, -1000, 32767)))
            val audio = client.synthesize("AIzaSyTest-key-abc", "tts-model", "note", "script", "Charon")
            val recorded = server.takeRequest()
            assertEquals("AIzaSyTest-key-abc", recorded.getHeader("x-goog-api-key"))
            assertFalse("Key leaked into URL", recorded.path!!.contains("AIzaSyTest-key-abc"))
            val body = recorded.body.readUtf8()
            assertTrue(body.contains("prebuiltVoiceConfig"))
            assertTrue(body.contains("Charon"))
            assertTrue(body.contains("AUDIO"))
            assertEquals(4, audio.samples.size)
            assertEquals(24000, audio.sampleRate)
        }

    @Test
    fun twoSpeakerPayloadUsesOfficialSpeakerVoiceConfigSchema() =
        runTest {
            enqueue(l16Response(shortArrayOf(0, 1)))
            client.synthesize("k", "tts-model", "note", "DJ: hi\nCALLER: yo", "Enceladus", callerVoice = "Kore")
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("multiSpeakerVoiceConfig"))
            assertTrue(body.contains("speakerVoiceConfigs"))
            assertTrue(body.contains("\"speaker\":\"DJ\""))
            assertTrue(body.contains("\"speaker\":\"CALLER\""))
            assertTrue(body.contains("\"voiceConfig\":{\"prebuiltVoiceConfig\":{\"voiceName\":\"Enceladus\"}}"))
            assertTrue(body.contains("\"voiceConfig\":{\"prebuiltVoiceConfig\":{\"voiceName\":\"Kore\"}}"))
        }

    @Test
    fun wavMimeTypeDecodesCleanly() =
        runTest {
            val wav = WavCodec.encode(shortArrayOf(0, 1000, -1000, 32767, -32768), 24000)
            val b64 = Base64.getEncoder().encodeToString(wav)
            enqueue("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/wav","data":"$b64"}}]}}]}""")
            val audio = client.synthesize("k", "tts-model", "", "script", "Charon")
            assertEquals(5, audio.samples.size)
            assertEquals(24000, audio.sampleRate)
        }

    @Test
    fun customRateIsParsedFromMimeType() =
        runTest {
            enqueue(l16Response(shortArrayOf(0, 1, 2, 3, 4, 5, 6, 7), rate = 16000))
            val audio = client.synthesize("k", "tts-model", "", "s", "Charon")
            assertEquals(16000, audio.sampleRate)
            assertEquals(8, audio.samples.size)
        }

    @Test
    fun missingAudioPartThrowsTypedDecodeException() =
        runTest {
            enqueue("""{"candidates":[{"content":{"parts":[{"text":"oops"}]}}]}""")
            val res = runCatching { client.synthesize("k", "tts-model", "", "s", "Charon") }
            assertTrue("Expected TtsDecodeException", res.exceptionOrNull() is TtsDecodeException)
        }

    @Test
    fun decodesInlineAudioEvenWhenPrecededByTextPartAndLlmSetsLowThinkingForGemini3() =
        runTest {
            val wav = WavCodec.encode(shortArrayOf(10, 20, 30), 24000)
            val b64 = Base64.getEncoder().encodeToString(wav)
            enqueue(
                """{"candidates":[{"content":{"parts":[{"text":"thinking"},{"inlineData":{"mimeType":"audio/wav","data":"$b64"}}]}}]}""",
            )
            val audio = client.synthesize("k", "tts-model", "", "s", "Charon")
            assertEquals(3, audio.samples.size)
            server.takeRequest() // consume TTS request

            val llm = GeminiLlmClient(OkHttpClient(), server.url("/v1beta").toString())
            enqueue("""{"candidates":[{"content":{"parts":[{"text":"Καλησπέρα υπόγειο."}]}}]}""")
            llm.generate("k", "gemini-3.8-flash", "sys", "usr")
            val g3Body = server.takeRequest().body.readUtf8()
            assertTrue("Gemini 3 must request low thinking", g3Body.contains("\"thinkingLevel\":\"low\""))

            enqueue("""{"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}""")
            llm.generate("k", "gemma-4-31b-it", "sys", "usr")
            val gemmaBody = server.takeRequest().body.readUtf8()
            assertTrue("Gemma must omit thinkingConfig", !gemmaBody.contains("thinkingConfig"))
        }
}
