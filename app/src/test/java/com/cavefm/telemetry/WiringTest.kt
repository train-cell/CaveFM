package com.cavefm.telemetry

import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.KeySlot
import com.cavefm.core.RedactedLogger
import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.RequestEvent
import com.cavefm.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WiringTest {
    @Test fun productionRouterUsesDurationsAndExclusions() {
        val events = mutableListOf<RequestEvent>()
        val score = EwmaModelScoreboard()
        val router =
            GeminiRouter(
                listOf(KeySlot("a", "dummy")),
                listOf("slow", "fast"),
                listOf("speech"),
                FakeClock(),
                observer =
                    ProviderObserver(score) {
                        events.add(it)
                    },
            )
        repeat(4) {
            router.recordSuccess("a", "slow", 3000)
            router.recordSuccess("a", "fast", 150)
        }
        assertEquals("fast", router.selectLlm().model)
        router.recordError("a", "fast", 429, "")
        assertEquals("slow", router.selectLlm().model)
        assertEquals(9, events.size)
        assertTrue(events.last().outcome.contains("429"))
    }

    @Test fun structuredProductionLogDropsPrivatePayloads() {
        val log = StructuredJsonlLogger(SecretRedactor())
        val lines = mutableListOf<String>()
        val logger = RedactedLogger(SecretRedactor(), structured = log, sink = { lines.add(it) })
        logger.w("Spotify GET /search?q=privateSong -> HTTP 401: payloadSecret", Exception("otherSecret"))
        logger.i("Audition OK: privateLine")
        val result = lines.joinToString() + log.filter().toString() + logger.recentLines().joinToString()
        for (value in listOf("privateSong", "payloadSecret", "otherSecret", "privateLine"))assertFalse(result.contains(value))
        assertEquals(1, log.filter(module = "Spotify", minLevel = "W").size)
    }
}
