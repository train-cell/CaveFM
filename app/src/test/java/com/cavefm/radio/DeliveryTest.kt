package com.cavefm.radio

import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.audio.playback.PlaybackResult
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.KeySlot
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.telemetry.TelemetryCollector
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeBreakFactory
import com.cavefm.testutil.FakeBroadcastLogDao
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeContextProvider
import com.cavefm.testutil.FakeFallbackSource
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.FakeMusicSource
import com.cavefm.testutil.FakeShoutoutSource
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DeliveryTest {
    private class Station(
        val scope: TestScope,
        val reject: Boolean = false,
        val hang: Boolean = false,
        val waitForPlayback: Boolean = false,
        val available: Boolean = true,
    ) {
        val music = FakeMusicSource()
        val producer = FakeBreakFactory()
        val queue = FakeShoutoutSource()
        val log = FakeBroadcastLogDao()
        val audio = FakeAudioPlayer()
        val stats = TelemetryCollector()
        val cfg = SettingsRepository(FakeKeyValueStore())
        val clock = FakeClock()
        val zone = java.time.ZoneId.of("Europe/Athens")
        val director =
            RadioDirector(
                music,
                object : PersonaSource {
                    override suspend fun all() = listOf(TestFixtures.persona())
                },
                FakeContextProvider(),
                object : BreakFactory {
                    override suspend fun produce(request: BreakRequest): BreakArtifact {
                        if (hang) awaitCancellation()
                        return producer.produce(request)
                    }
                },
                object : FallbackSource {
                    override suspend fun random() = if (available) FakeFallbackSource().random() else null
                },
                queue,
                log,
                object : AudioPlayer by audio {
                    override suspend fun play(
                        pcm: FloatArray,
                        sampleRate: Int,
                        requiresPause: Boolean,
                    ): PlaybackResult {
                        if (waitForPlayback) awaitCancellation()
                        return audio.play(pcm, sampleRate, requiresPause).copy(success = !reject)
                    }
                },
                cfg,
                clock,
                scope,
                schedule = BroadcastScheduleController(FakeKeyValueStore(), clock, zone),
                telemetry = stats,
            )

        init {
            queue.pending.add(ShoutoutItem(id = 7, sender = "Listener", message = "Γεια"))
        }

        suspend fun tick(
            id: String,
            ms: Long = 0,
        ) {
            music.track = TestFixtures.track(id = id, progressMs = ms)
            director.pollOnce()
            scope.runCurrent()
        }

        fun assertNotDelivered() {
            assertTrue(queue.consumed.isEmpty())
            assertTrue(log.inserted.isEmpty())
            assertTrue(
                stats.snapshot.value.breaksAiredByType
                    .isEmpty(),
            )
            assertNull(director.state.value.lastQuote)
        }
    }

    @Test
    fun queueChangeDropsArmedCueWithoutLosingDedication() =
        runTest {
            val s = Station(this)
            s.music.queued = TestFixtures.track("B")
            s.tick("A", 170000)
            assertEquals(
                7L,
                s.director.state.value.armed
                    ?.shoutoutId,
            )
            s.director.queueChanged()
            assertNull(s.director.state.value.armed)
            assertNull(s.director.state.value.nextTrack)
            s.tick("C")
            s.assertNotDelivered()
            assertEquals(1, s.queue.pending.size)
        }

    @Test fun failedWakeupDoesNotReplayFallbackOnEachPoll() =
        runTest {
            val s = Station(this)
            val now = s.clock.now(s.zone)
            s.cfg.update { it.copy(morningWakeupEnabled = true, morningWakeupHour = now.hour, morningWakeupMinute = now.minute) }
            s.producer.failWith = IllegalStateException()
            repeat(4) { s.tick("A") }
            assertEquals(1, s.producer.produceCount)
            assertEquals(1, s.audio.plays.size)
        }

    @Test
    fun missingFileNeverConsumesMessage() =
        runTest {
            val s = Station(this)
            s.tick("A", 170000)
            assertTrue(
                File(
                    s.director.state.value.armed!!
                        .filePath,
                ).delete(),
            )
            s.tick("B")
            assertTrue(s.audio.plays.isEmpty())
            s.assertNotDelivered()
        }

    @Test
    fun rejectedPlaybackNeverAdvancesClockOrHistory() =
        runTest {
            val s = Station(this, reject = true)
            s.tick("A", 170000)
            s.tick("B")
            assertEquals(1, s.audio.plays.size)
            s.assertNotDelivered()
        }

    @Test
    fun fallbackPreservesShoutout() =
        runTest {
            val s = Station(this)
            s.producer.failWith = IllegalStateException()
            s.tick("A", 170000)
            s.tick("B")
            assertEquals(
                "OFFLINE_FALLBACK",
                s.log.inserted
                    .single()
                    .segmentType,
            )
            assertTrue(s.queue.consumed.isEmpty())
        }

    @Test
    fun noAssetIsAMiss() =
        runTest {
            val s = Station(this, available = false)
            s.producer.failWith = IllegalStateException()
            s.tick("A", 170000)
            assertEquals(1, s.stats.snapshot.value.pregenMissedDeadlines)
            assertEquals(0f, s.stats.snapshot.value.preGenSlaPercent, 0f)
        }

    @Test
    fun cancellingASlowRenderCannotArmFallback() =
        runTest {
            val s = Station(this, hang = true)
            s.tick("A", 170000)
            s.tick("B")
            assertEquals(1, s.stats.snapshot.value.pregenMissedDeadlines)
            assertEquals(0, s.stats.snapshot.value.pregenHits)
            assertNull(s.director.state.value.armed)
        }

    @Test
    fun mutedCueCannotFireLaterOrViaPad() =
        runTest {
            val s = Station(this)
            s.tick("A", 170000)
            s.director.setMuted(true)
            s.director.forceBreak()
            s.tick("B")
            s.director.setMuted(false)
            s.tick("C")
            assertTrue(s.audio.plays.isEmpty())
            s.assertNotDelivered()
        }

    @Test
    fun dedicationWaitsForItsOwnTrack() =
        runTest {
            val s = Station(this)
            s.queue.pending[0] =
                s.queue.pending
                    .single()
                    .copy(requestedTrackUri = "spotify:track:C")
            s.music.queued = TestFixtures.track("B")
            s.tick("A", 170000)
            assertNull(s.director.state.value.armed)
            s.music.queued = TestFixtures.track("C")
            s.tick("B", 170000)
            assertEquals(
                7L,
                s.director.state.value.armed
                    ?.shoutoutId,
            )
            s.tick("D")
            s.assertNotDelivered()
        }

    @Test
    fun anonymous404DisablesAllKeysForThatModelOnly() {
        val clock = FakeClock()
        val router = GeminiRouter(listOf(KeySlot("a", "x"), KeySlot("b", "y")), listOf("old", "live"), listOf("voice"), clock)
        assertEquals(GeminiRouter.MODEL_DISABLE_MS, router.recordError("a", "old", 404, ""))
        assertEquals("live", router.selectLlm().model)
        clock.advanceBy(GeminiRouter.MODEL_DISABLE_MS)
        assertEquals("old", router.selectLlm().model)
    }
}
