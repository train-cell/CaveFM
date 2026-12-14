package com.cavefm.brain

import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GeminiRouterTest {
    private fun keys(n: Int) = (0 until n).map { KeySlot("key_$it", "AIzaSyKey$it-0123456789abcdef") }

    private fun router(
        k: List<KeySlot>,
        llm: List<String> = listOf("m1"),
        tts: List<String> = listOf("t1"),
        clock: FakeClock = FakeClock(),
    ) = GeminiRouter(k, llm, tts, clock)

    @Test
    fun modelFirstRoundRobinDistributesEvenlyAcrossKeys() {
        val r = router(keys(3))
        val counts = mutableMapOf<String, Int>()
        repeat(6) {
            val sel = r.selectLlm()
            counts[sel.key.keyId] = (counts[sel.key.keyId] ?: 0) + 1
        }
        assertEquals(mapOf("key_0" to 2, "key_1" to 2, "key_2" to 2), counts)
    }

    @Test
    fun rpm429SetsExact65sCooldownSkipsAt64sAndRecoversAt65s() {
        val clock = FakeClock()
        val r = router(keys(2), clock = clock)
        val first = r.selectLlm()
        assertEquals(65_000L, r.recordError(first.key.keyId, "m1", 429, "Quota exceeded per minute RPM"))
        assertEquals(65_000L, r.cooldownRemaining(first.key.keyId, "m1", clock.epochMillis()))
        clock.advanceBy(64_000L)
        assertFalse(r.selectLlm().key.keyId == first.key.keyId)
        clock.advanceBy(1_000L)
        assertEquals(0L, r.cooldownRemaining(first.key.keyId, "m1", clock.epochMillis()))
    }

    @Test
    fun rpd429CooldownLandsOnNextPacific0005AcrossWinterSummerAndDstSpringForward() {
        // Winter (PST = UTC-8): 12:00 PST -> 00:05 PST next day = 08:05 UTC
        val winter = FakeClock(Instant.parse("2025-01-15T20:00:00Z").toEpochMilli())
        val rw = router(keys(1), clock = winter)
        rw.recordError("key_0", "m1", 429, "GenerateRequestsPerDay")
        assertEquals(
            Instant.parse("2025-01-16T08:05:00Z").toEpochMilli(),
            winter.epochMillis() + rw.cooldownRemaining("key_0", "m1"),
        )

        // Summer (PDT = UTC-7): 12:00 PDT -> 00:05 PDT next day = 07:05 UTC
        val summer = FakeClock(Instant.parse("2025-07-15T19:00:00Z").toEpochMilli())
        val rs = router(keys(1), clock = summer)
        rs.recordError("key_0", "m1", 429, "daily quota")
        assertEquals(
            Instant.parse("2025-07-16T07:05:00Z").toEpochMilli(),
            summer.epochMillis() + rs.cooldownRemaining("key_0", "m1"),
        )

        // Spring-forward boundary (2026-03-08 02:00 PST -> 03:00 PDT):
        // At 2026-03-08T12:00:00Z (PDT), next 00:05 America/Los_Angeles is 2026-03-09T07:05:00Z.
        val dst = FakeClock(Instant.parse("2026-03-08T12:00:00Z").toEpochMilli())
        val rd = router(keys(1), clock = dst)
        rd.recordError("key_0", "m1", 429, "PerDay")
        assertEquals(
            Instant.parse("2026-03-09T07:05:00Z").toEpochMilli(),
            dst.epochMillis() + rd.cooldownRemaining("key_0", "m1"),
        )
    }

    @Test
    fun allKeysCooledOnModelOneDropsToModelTwoAndRecovers() {
        val clock = FakeClock()
        val r = router(keys(2), llm = listOf("m1", "m2"), clock = clock)
        r.recordError("key_0", "m1", 429, "RPM")
        r.recordError("key_1", "m1", 429, "RPM")
        assertEquals("m2", r.selectLlm().model)
        clock.advanceBy(65_000L)
        assertEquals("m1", r.selectLlm().model)
    }

    @Test
    fun server503Sets30sCooldownAnd404DisablesModelFor6Hours() {
        val clock = FakeClock()
        val r = router(keys(1), llm = listOf("m1", "m2"), clock = clock)
        assertEquals(30_000L, r.recordError("key_0", "m1", 503, "upstream"))
        assertEquals(30_000L, r.cooldownRemaining("key_0", "m1"))
        r.recordError("key_0", "m1", 404, "models/m1 not found")
        assertTrue(r.isModelDisabled("m1"))
        assertFalse(r.isModelDisabled("m2"))
        assertEquals("m2", r.selectLlm().model)
    }

    @Test
    fun unauthorized401QuarantinesKeyAndExhaustionThrows() {
        val r = router(keys(1))
        r.recordError("key_0", "m1", 401, "API key not valid")
        assertTrue(r.isKeyQuarantined("key_0"))
        assertTrue(r.alerts.any { it is GeminiRouter.StationAlertEvent.KeyInvalid && it.keyId == "key_0" })
        assertTrue(runCatching { r.selectLlm() }.exceptionOrNull() is AllProvidersExhaustedException)
    }

    @Test
    fun llmClientAndKeyVerifierSendApiKeyInHeaderNeverUrl() =
        runTest {
            val server = MockWebServer()
            server.start()
            try {
                val secretKey = "AIzaSyHeaderOnlyCheck-9876543210abc"
                server.enqueue(
                    MockResponse().setResponseCode(200).setBody(
                        """{"candidates":[{"content":{"parts":[{"text":"Εδώ Cave FM."}]}}]}""",
                    ),
                )
                val llm = GeminiLlmClient(OkHttpClient(), server.url("/v1beta").toString())
                assertEquals("Εδώ Cave FM.", llm.generate(secretKey, "gemini-3.8-flash", "sys", "usr"))
                val req1 = server.takeRequest()
                assertEquals(secretKey, req1.getHeader("x-goog-api-key"))
                assertFalse("API key leaked into LLM URL", req1.path!!.contains(secretKey))
                assertFalse("Query param ?key= used", req1.path!!.contains("key="))
                assertTrue(req1.body.readUtf8().contains("\"systemInstruction\""))

                // Gemma models fold system prompt into contents so they never reject systemInstruction.
                server.enqueue(
                    MockResponse().setResponseCode(200).setBody(
                        """{"candidates":[{"content":{"parts":[{"text":"Gemma OK"}]}}]}""",
                    ),
                )
                assertEquals("Gemma OK", llm.generate(secretKey, "gemma-4-31b-it", "Be caustic", "Track: Nightcall"))
                val gemmaBody = server.takeRequest().body.readUtf8()
                assertFalse(gemmaBody.contains("\"systemInstruction\""))
                assertTrue(gemmaBody.contains("Be caustic"))

                server.enqueue(
                    MockResponse().setResponseCode(200).setBody(
                        """{"models":[{"name":"models/gemini-3.8-flash"},{"name":"models/gemini-3.8-flash-tts"}]}""",
                    ),
                )
                val verifier = GeminiKeyVerifier(OkHttpClient(), server.url("/v1beta").toString())
                val results = verifier.verifyKeys(listOf(KeySlot("key_0", secretKey)), listOf("gemini-3.8-flash", "missing-model"))
                val req2 = server.takeRequest()
                assertEquals(secretKey, req2.getHeader("x-goog-api-key"))
                assertFalse("API key leaked into models URL", req2.path!!.contains(secretKey))
                assertTrue(results.single().ok)
                assertEquals(listOf("missing-model"), results.single().missingConfiguredModels)
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun concurrentSelectionsAndMetricsStayThreadSafe() =
        runTest {
            val r = router(keys(3), llm = listOf("m1", "m2"))
            (1..12)
                .map { i ->
                    async(Dispatchers.Default) {
                        val sel = r.selectLlm()
                        if (i == 1) r.recordError(sel.key.keyId, sel.model, 429, "RPM") else r.recordSuccess(sel.key.keyId, sel.model)
                    }
                }.awaitAll()
            val totalSuccess = r.metrics().sumOf { it.successCount }
            val total429 = r.metrics().sumOf { it.error429Rpm }
            assertEquals(11, totalSuccess)
            assertEquals(1, total429)
            assertTrue(r.metrics().none { it.keyId.contains("AIza") })
        }
}
