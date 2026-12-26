package com.cavefm.radio

import com.cavefm.brain.AllProvidersExhaustedException
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class FormatClockAndDirectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val config = FormatClockConfig()

    // ---------- Pure FormatClock ----------

    @Test
    fun priorityMatrixEnforcesExactOrder() {
        val due = FormatClockState(tracksSinceSkit = 9, tracksSinceDjBreak = 4, tracksSinceStinger = 2, nextDjBreakTarget = 3)
        assertEquals(SegmentType.LISTENER_SHOUTOUT, FormatClock.decide(due, config, true, true, true, true)?.segment)
        assertEquals(SegmentType.SHIFT_HANDOVER, FormatClock.decide(due, config, false, true, true, true)?.segment)
        assertEquals(SegmentType.NEWS_BULLETIN, FormatClock.decide(due, config, false, false, true, true)?.segment)
        assertEquals(SegmentType.PARODY_SKIT, FormatClock.decide(due, config, false, false, false, false)?.segment)
        assertEquals(
            SegmentType.TRACK_BRIDGE,
            FormatClock.decide(due.copy(tracksSinceSkit = 0), config, false, false, false, false)?.segment,
        )
        assertEquals(
            SegmentType.STINGER,
            FormatClock.decide(FormatClockState(tracksSinceStinger = 2), config, false, false, false, false)?.segment,
        )
        assertNull(FormatClock.decide(FormatClockState(), config, false, false, false, false))
    }

    @Test
    fun everyFourthLiveBreakIsCallerBitAndNewsCooldownResetsOnAir() {
        val fourth = FormatClockState(tracksSinceDjBreak = 3, nextDjBreakTarget = 3, liveBreaksAired = 3)
        val decision = FormatClock.decide(fourth, config, false, false, false, false)
        assertEquals(SegmentType.CALLER_BIT, decision?.segment)
        assertTrue(decision!!.twoSpeaker)

        val t0 = 1_000_000_000L
        val airedNews = FormatClock.onSegmentAired(FormatClockState(), SegmentType.NEWS_BULLETIN, t0) { 3 }
        assertFalse("News must cool down for 120m", FormatClock.newsDue(airedNews, config, t0 + 119 * 60_000L))
        assertTrue("News must become due at 120m", FormatClock.newsDue(airedNews, config, t0 + 120 * 60_000L))
    }

    // ---------- RadioDirector state machine ----------

    private class Harness(
        val music: FakeMusicSource = FakeMusicSource(),
        val context: FakeContextProvider = FakeContextProvider(),
        val breaks: FakeBreakFactory = FakeBreakFactory(),
        val fallbacks: FallbackSource = FakeFallbackSource(),
        val shoutouts: FakeShoutoutSource = FakeShoutoutSource(),
        val log: FakeBroadcastLogDao = FakeBroadcastLogDao(),
        val player: FakeAudioPlayer = FakeAudioPlayer(),
        val clock: FakeClock = FakeClock(),
        val personas: List<DjPersona> = listOf(TestFixtures.persona("Static", 7, 15)),
        val cacheDir: File? = null,
    ) {
        val settingsRepo = SettingsRepository(FakeKeyValueStore())
        lateinit var director: RadioDirector

        fun attach(scope: CoroutineScope) {
            director =
                RadioDirector(
                    music = music,
                    personas =
                        object : PersonaSource {
                            override suspend fun all() = personas
                        },
                    context = context,
                    breaks = breaks,
                    fallbacks = fallbacks,
                    shoutouts = shoutouts,
                    logDao = log,
                    player = player,
                    settingsRepo = settingsRepo,
                    clock = clock,
                    scope = scope,
                    newBreakTarget = { 3 },
                    breaksCacheDir = cacheDir,
                )
        }
    }

    @Test
    fun ignoresShortTracksAndMutedStation() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.track = TestFixtures.track(durationMs = 60_000, progressMs = 50_000)
            h.director.pollOnce()
            runCurrent()
            assertEquals(0, h.breaks.produceCount)

            h.director.setMuted(true)
            h.music.track = TestFixtures.track(id = "t2", durationMs = 240_000, progressMs = 180_000)
            h.director.pollOnce()
            runCurrent()
            assertEquals("Muted station must burn zero LLM calls", 0, h.breaks.produceCount)
        }

    @Test
    fun preGenFiresExactlyOnceAt65PercentAndForwardsNextTrack() =
        runTest {
            val h = Harness()
            h.settingsRepo.update { it.copy(allowSourceMetadataToAi = true) }
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.queued = TestFixtures.track(id = "t_next", name = "Opr", artist = "Gesaffelstein")
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 150_000) // 62.5%
            h.director.pollOnce()
            runCurrent()
            assertEquals(0, h.breaks.produceCount)

            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000) // 66.7%
            h.director.pollOnce()
            assertEquals(DirectorPhase.PRE_GENERATING, h.director.state.value.phase)
            runCurrent()
            assertEquals(DirectorPhase.ARMED, h.director.state.value.phase)
            assertEquals("Opr — Gesaffelstein", h.context.lastNextTrack)

            // Polling same track again never double-fires.
            h.director.pollOnce()
            runCurrent()
            assertEquals(1, h.breaks.produceCount)
        }

    @Test
    fun armedBreakFiresOnTrackTransitionAndPrunesStaleCache() =
        runTest {
            val cache = tempFolder.newFolder("breaks")
            repeat(5) { idx ->
                File(cache, "old_$idx.wav").apply {
                    writeBytes(byteArrayOf(1))
                    setLastModified(1000L + idx)
                }
            }
            val h = Harness(cacheDir = cache)
            h.settingsRepo.update { it.copy(audio = it.audio.copy(cacheMaxFiles = 2)) }
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000)
            h.director.pollOnce()
            runCurrent()
            h.music.track = TestFixtures.track(id = "t2", name = "Next", artist = "Artist", durationMs = 240_000, progressMs = 0)
            h.director.pollOnce()
            runCurrent()
            assertEquals(1, h.player.plays.size)
            assertEquals(DirectorPhase.MONITORING, h.director.state.value.phase)
            assertNull(h.director.state.value.armed)
            assertEquals(1, h.log.inserted.size)
            h.director.maintain()
            assertTrue("Cache pruner must cap files at cacheMaxFiles=2", (cache.listFiles()?.size ?: 0) <= 2)
        }

    @Test
    fun exhaustionFallsBackToOfflineAsset() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.breaks.failWith = AllProvidersExhaustedException(4)
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000)
            h.director.pollOnce()
            runCurrent()
            val armed = h.director.state.value.armed
            assertNotNull(armed)
            assertEquals(SegmentType.OFFLINE_FALLBACK, armed!!.segmentType)
            assertEquals(1, h.director.state.value.offlineFallbacks)
        }

    @Test
    fun shiftHandoverSwitchesPlaylistAndShoutoutConsumesOnTransition() =
        runTest {
            val static = TestFixtures.persona("Static", 7, 15).copy(assignedPlaylistUri = "spotify:playlist:morning")
            val echo = TestFixtures.persona("Echo", 23, 7).copy(assignedPlaylistUri = "spotify:playlist:night")
            val h = Harness(personas = listOf(static, echo))
            h.attach(this)
            h.clock.set(Instant.parse("2025-01-15T08:00:00Z").toEpochMilli()) // 10:00 Athens
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 10_000)
            h.director.pollOnce()
            assertEquals(
                "Static",
                h.director.state.value.activePersona
                    ?.name,
            )

            h.clock.set(Instant.parse("2025-01-15T21:30:00Z").toEpochMilli()) // 23:30 Athens
            h.director.pollOnce()
            runCurrent()
            assertEquals(
                "Echo",
                h.director.state.value.activePersona
                    ?.name,
            )
            assertTrue(h.music.contextsPlayed.contains("spotify:playlist:night"))
            assertEquals(
                SegmentType.SHIFT_HANDOVER,
                h.director.state.value.armed
                    ?.segmentType,
            )

            // Transition fires handover, then shoutout queues and consumes.
            h.music.track = TestFixtures.track(id = "t2", durationMs = 240_000, progressMs = 0)
            h.director.pollOnce()
            runCurrent()
            h.shoutouts.pending.add(ShoutoutItem(id = 7, sender = "Nikos", message = "Γεια από Περιστέρι"))
            h.music.track = TestFixtures.track(id = "t2", durationMs = 240_000, progressMs = 170_000)
            h.director.pollOnce()
            runCurrent()
            assertEquals(
                7L,
                h.director.state.value.armed
                    ?.shoutoutId,
            )
            h.music.track = TestFixtures.track(id = "t3", durationMs = 240_000, progressMs = 0)
            h.director.pollOnce()
            runCurrent()
            assertEquals(listOf(7L), h.shoutouts.consumed)
        }

    @Test
    fun offlineFallbackResetsBreakCounterAndManualDeckFiresImmediately() =
        runTest {
            val reset =
                FormatClock.onSegmentAired(
                    FormatClockState(tracksSinceDjBreak = 4, nextDjBreakTarget = 3),
                    SegmentType.OFFLINE_FALLBACK,
                    nowEpochMs = 1_000L,
                    newBreakTarget = { 4 },
                )
            assertEquals(0, reset.tracksSinceDjBreak)
            assertEquals(4, reset.nextDjBreakTarget)

            val h = Harness()
            h.attach(this)
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 20_000)
            h.director.forceBreak()
            h.director.pollOnce()
            runCurrent()
            assertEquals(1, h.player.plays.size)
            assertEquals(DirectorPhase.MONITORING, h.director.state.value.phase)
        }
}
