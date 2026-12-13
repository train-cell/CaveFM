package com.cavefm.brain

import com.cavefm.testutil.FakeClock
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
    ) = GeminiRouter(k, llm, tts, FakeClock())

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
    fun rpm429SetsExact65sCooldownAndFailsOver() {
        val clock = FakeClock()
        val r = GeminiRouter(keys(2), listOf("m1"), listOf("t1"), clock)
        val first = r.selectLlm()
        val applied = r.recordError(first.key.keyId, "m1", 429, "Quota exceeded per minute RPM")
        assertEquals(65_000L, applied)
        assertEquals(65_000L, r.cooldownRemaining(first.key.keyId, "m1", clock.epochMillis()))
        // Next selection must skip the cooled key and use the other one.
        val next = r.selectLlm()
        assertFalse(next.key.keyId == first.key.keyId)
    }

    @Test
    fun rpd429CooldownLandsOnNextPacific0005InWinter() {
        val clock = FakeClock(Instant.parse("2025-01-15T20:00:00Z").toEpochMilli()) // 12:00 PST
        val r = GeminiRouter(keys(1), listOf("m1"), listOf("t1"), clock)
        r.recordError("key_0", "m1", 429, "GenerateRequestsPerDay per day quota")
        val expected = Instant.parse("2025-01-16T08:05:00Z").toEpochMilli() // 00:05 PST next day
        assertEquals(expected, clock.epochMillis() + r.cooldownRemaining("key_0", "m1", clock.epochMillis()))
    }

    @Test
    fun rpd429CooldownLandsOnNextPacific0005InSummer() {
        val clock = FakeClock(Instant.parse("2025-07-15T19:00:00Z").toEpochMilli()) // 12:00 PDT
        val r = GeminiRouter(keys(1), listOf("m1"), listOf("t1"), clock)
        r.recordError("key_0", "m1", 429, "daily quota GenerateRequestsPerDay")
        val expected = Instant.parse("2025-07-16T07:05:00Z").toEpochMilli() // 00:05 PDT next day
        assertEquals(expected, clock.epochMillis() + r.cooldownRemaining("key_0", "m1", clock.epochMillis()))
    }

    @Test
    fun allKeysCooledOnModelOneDropsToModelTwo() {
        val r = router(keys(2), llm = listOf("m1", "m2"))
        r.recordError("key_0", "m1", 429, "RPM")
        r.recordError("key_1", "m1", 429, "RPM")
        val sel = r.selectLlm()
        assertEquals("m2", sel.model)
    }

    @Test
    fun server503Sets30sCooldown() {
        val clock = FakeClock()
        val r = router(keys(1))
        val applied = r.recordError("key_0", "m1", 503, "upstream")
        assertEquals(30_000L, applied)
        assertEquals(30_000L, r.cooldownRemaining("key_0", "m1", clock.epochMillis()))
    }

    @Test
    fun notFound404DisablesModelFor6Hours() {
        val clock = FakeClock()
        val r = router(keys(1), llm = listOf("m1", "m2"))
        r.recordError("key_0", "m1", 404, "models/m1 not found")
        assertTrue(r.isModelDisabled("m1", clock.epochMillis()))
        assertFalse(r.isModelDisabled("m2", clock.epochMillis()))
        assertEquals("m2", r.selectLlm().model)
    }

    @Test
    fun unauthorized401QuarantinesKeyAndEmitsAlert() {
        val clock = FakeClock()
        val r = router(keys(1))
        r.recordError("key_0", "m1", 401, "API key not valid")
        assertTrue(r.isKeyQuarantined("key_0", clock.epochMillis()))
        assertTrue(r.alerts.any { it is GeminiRouter.StationAlertEvent.KeyInvalid })
    }

    @Test
    fun totalExhaustionThrows() {
        val r = router(keys(1))
        r.recordError("key_0", "m1", 429, "RPM")
        runCatching { r.selectLlm() }.let {
            assertTrue(it.exceptionOrNull() is AllProvidersExhaustedException)
        }
    }

    @Test
    fun apiKeyNeverAppearsInModelOrKeyId() {
        val r = router(keys(1))
        val sel = r.selectLlm()
        assertFalse(sel.model.contains("AIza"))
        assertFalse(sel.key.keyId.contains("AIza"))
    }
}
