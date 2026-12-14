package com.cavefm.brain

import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class CooldownPersistenceAndBudgetTest {
    @Test
    fun reorderedKeysNeverInheritAnotherKeysCooldown() {
        val clock = FakeClock(startEpochMs = 1_750_000_000_000L)
        val firstKey = "AIza-first-key-secret-value-001"
        val secondKey = "AIza-second-key-secret-value-002"
        val fp1 = KeyFingerprint.of(firstKey)
        val fp2 = KeyFingerprint.of(secondKey)

        val routerA =
            GeminiRouter(
                keys = listOf(KeySlot(fp1, firstKey), KeySlot(fp2, secondKey)),
                llmModels = listOf("m1", "m2"),
                ttsModels = listOf("t1"),
                clock = clock,
            )
        routerA.recordError(fp1, "m1", 429, "GenerateRequestsPerDayPerProjectPerModel-FreeTier")
        routerA.recordError(fp2, "m2", 404, "not found")
        val persisted = routerA.exportState()

        // Reorder keys: secondKey is now first; firstKey is second!
        val routerB =
            GeminiRouter(
                keys = listOf(KeySlot(fp2, secondKey), KeySlot(fp1, firstKey)),
                llmModels = listOf("m1", "m2"),
                ttsModels = listOf("t1"),
                clock = clock,
            )
        routerB.restoreState(persisted)

        // fp1 still cooled on m1; fp2 is usable on m1; m2 is disabled globally
        assertTrue(routerB.cooldownRemaining(fp1, "m1") > 0L)
        assertEquals(0L, routerB.cooldownRemaining(fp2, "m1"))
        assertTrue(routerB.isModelDisabled("m2"))
        val picked = routerB.selectLlm()
        assertEquals(fp2, picked.key.keyId)
        assertEquals("m1", picked.model)
    }

    @Test
    fun restoreIgnoresExpiredMetricsAndHandlesDeletedKeysAndDstPacific() {
        // 2026-03-08 is US Pacific spring-forward DST transition day
        val beforeDst = ZonedDateTime.parse("2026-03-08T00:01:00-08:00[America/Los_Angeles]").toInstant().toEpochMilli()
        val clock = FakeClock(startEpochMs = beforeDst)
        val fp1 = KeyFingerprint.of("key-alpha")
        val fpDeleted = KeyFingerprint.of("key-deleted")
        val router =
            GeminiRouter(
                keys = listOf(KeySlot(fp1, "key-alpha")),
                llmModels = listOf("m1"),
                ttsModels = listOf("t1"),
                clock = clock,
            )
        val legacyMetrics =
            listOf(
                KeyModelMetrics(fp1, "m1", successCount = 3, error429Rpd = 1, cooldownUntilEpochMs = beforeDst - 1_000L),
                KeyModelMetrics(fpDeleted, "m1", error429Rpm = 2, cooldownUntilEpochMs = beforeDst + 60_000L),
            )
        router.restoreMetrics(legacyMetrics)
        assertEquals(0L, router.cooldownRemaining(fp1, "m1"))
        assertEquals(fp1, router.selectLlm().key.keyId)

        // Trigger RPD cooldown before 00:05 Pacific -> expires at 00:05 same day
        val cd = router.recordError(fp1, "m1", 429, "daily quota")
        assertEquals(4 * 60_000L, cd)
        clock.advanceBy(4 * 60_000L + 1)
        assertEquals(0L, router.cooldownRemaining(fp1, "m1"))
    }

    @Test
    fun stateStoreIgnoresCorruptJsonGracefully() {
        val store = FakeKeyValueStore()
        store.putString(RouterStateStore.KEY, "{corrupt json")
        val loaded = RouterStateStore(store).load()
        assertTrue(loaded.pairCooldowns.isEmpty())
        assertTrue(loaded.modelDisables.isEmpty())
    }

    @Test
    fun synthesisBudgetEnforcesDailyLimitNightReserveAndConcurrency() =
        runTest {
            val clock = FakeClock(startEpochMs = ZonedDateTime.parse("2026-12-14T14:00:00+02:00[Europe/Athens]").toInstant().toEpochMilli())
            val store = FakeKeyValueStore()
            val budget =
                SynthesisBudget(
                    store = store,
                    clock = clock,
                    zoneId = java.time.ZoneId.of("Europe/Athens"),
                    dailyLimit = 10,
                    nightReserve = 3,
                )

            // Daytime batch can use up to dailyLimit - nightReserve = 7 slots
            val results = (1..10).map { async { budget.tryAcquire(SynthesisPurpose.BATCH) } }.awaitAll()
            assertEquals(7, results.count { it })
            assertFalse(budget.tryAcquire(SynthesisPurpose.PREVIEW))
            assertFalse(budget.tryAcquire(SynthesisPurpose.LIVE))

            // Night shift (23:30 Athens) unlocks the 3 reserved slots for LIVE only
            clock.advanceBy(9 * 3600_000L + 30 * 60_000L)
            assertFalse(budget.tryAcquire(SynthesisPurpose.BATCH))
            assertTrue(budget.tryAcquire(SynthesisPurpose.LIVE))
            assertTrue(budget.tryAcquire(SynthesisPurpose.LIVE))
            assertTrue(budget.tryAcquire(SynthesisPurpose.LIVE))
            assertFalse(budget.tryAcquire(SynthesisPurpose.LIVE))

            val snap = budget.snapshot()
            assertEquals(7, snap.batchUsed)
            assertEquals(3, snap.liveUsed)
            assertEquals(0, snap.previewUsed)
            assertEquals(0, snap.remainingTotal)

            // Reloading from store preserves counters on the same day
            val reloaded = SynthesisBudget(store, clock, java.time.ZoneId.of("Europe/Athens"), dailyLimit = 10, nightReserve = 3)
            assertEquals(10, reloaded.snapshot().totalUsed)

            // Advancing past midnight resets daily budget
            clock.advanceBy(2 * 3600_000L)
            assertTrue(reloaded.tryAcquire(SynthesisPurpose.BATCH))
            assertEquals(1, reloaded.snapshot().batchUsed)
        }
}
