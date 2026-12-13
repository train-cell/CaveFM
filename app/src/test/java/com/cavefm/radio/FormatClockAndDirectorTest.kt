package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.audio.playback.PlaybackResult
import com.cavefm.brain.AllProvidersExhaustedException
import com.cavefm.brain.BroadcastContext
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class FormatClockAndDirectorTest {
    // ---------- Pure FormatClock ----------

    private val config = FormatClockConfig()

    @Test
    fun priorityShoutoutBeatsEverything() {
        val state = FormatClockState(tracksSinceSkit = 9, tracksSinceDjBreak = 4, tracksSinceStinger = 2, nextDjBreakTarget = 3)
        val d =
            FormatClock.decide(
                state,
                config,
                pendingShoutout = true,
                shiftBoundaryCrossed = true,
                newsElapsed = true,
                newsAvailable = true,
            )
        assertEquals(SegmentType.LISTENER_SHOUTOUT, d?.segment)
    }

    @Test
    fun priorityShiftHandoverBeatsNews() {
        val d = FormatClock.decide(FormatClockState(), config, false, true, true, true)
        assertEquals(SegmentType.SHIFT_HANDOVER, d?.segment)
    }

    @Test
    fun priorityNewsBeatsSkitAndBreak() {
        val state = FormatClockState(tracksSinceSkit = 9, tracksSinceDjBreak = 4, nextDjBreakTarget = 3)
        val d = FormatClock.decide(state, config, false, false, true, true)
        assertEquals(SegmentType.NEWS_BULLETIN, d?.segment)
    }

    @Test
    fun skitThenDjBreakThenStingerOrder() {
        val skitDue = FormatClockState(tracksSinceSkit = 9)
        assertEquals(SegmentType.PARODY_SKIT, FormatClock.decide(skitDue, config, false, false, false, false)?.segment)
        val breakDue = FormatClockState(tracksSinceDjBreak = 3, nextDjBreakTarget = 3)
        assertEquals(SegmentType.TRACK_BRIDGE, FormatClock.decide(breakDue, config, false, false, false, false)?.segment)
        val stingerDue = FormatClockState(tracksSinceStinger = 2)
        assertEquals(SegmentType.STINGER, FormatClock.decide(stingerDue, config, false, false, false, false)?.segment)
        assertNull(FormatClock.decide(FormatClockState(), config, false, false, false, false))
    }

    @Test
    fun everyFourthLiveBreakIsCallerBit() {
        val second = FormatClockState(tracksSinceDjBreak = 3, nextDjBreakTarget = 3, liveBreaksAired = 1)
        assertEquals(SegmentType.TRACK_BRIDGE, FormatClock.decide(second, config, false, false, false, false)?.segment)
        val fourth = FormatClockState(tracksSinceDjBreak = 3, nextDjBreakTarget = 3, liveBreaksAired = 3)
        val d = FormatClock.decide(fourth, config, false, false, false, false)
        assertEquals(SegmentType.CALLER_BIT, d?.segment)
        assertTrue(d!!.twoSpeaker)
    }

    @Test
    fun countersAdvanceAndResetCorrectly() {
        var s = FormatClockState()
        s = FormatClock.onTrackPlayed(s)
        s = FormatClock.onTrackPlayed(s)
        assertEquals(2, s.tracksSinceSkit)
        assertEquals(2, s.tracksSinceDjBreak)
        assertEquals(2, s.tracksSinceStinger)
        s = FormatClock.onSegmentAired(s, SegmentType.STINGER) { 3 }
        assertEquals(0, s.tracksSinceStinger)
        assertEquals(2, s.tracksSinceDjBreak)
        s = FormatClock.onSegmentAired(s, SegmentType.TRACK_BRIDGE) { 4 }
        assertEquals(0, s.tracksSinceDjBreak)
        assertEquals(1, s.liveBreaksAired)
        assertEquals(4, s.nextDjBreakTarget)
    }

    // ---------- RadioDirector state machine ----------

    private class FakeMusic : MusicSource {
        var track: TrackInfo? = null
        var contextsPlayed = mutableListOf<String?>()

        override suspend fun state() = track

        override suspend fun nextInQueue(): TrackInfo? = null

        override suspend fun playContext(uri: String?): Boolean {
            contextsPlayed.add(uri)
            return true
        }
    }

    private class FakeContext : ContextProvider {
        var headline: String? = null

        override suspend fun snapshot(
            segment: SegmentType,
            shiftId: String,
            djName: String,
            prevTrack: String?,
            nextTrack: String?,
            shoutout: String?,
            avoidHistory: List<com.cavefm.brain.AvoidEntry>,
        ) = BroadcastContext(segment, shiftId, djName, "02:00", "11C", prevTrack, nextTrack, null, shoutout)

        override suspend fun freshHeadline() = headline

        override suspend fun markHeadlineUsed(title: String) {}
    }

    private class FakeBreaks : BreakFactory {
        var produceCount = 0
        var failWith: Exception? = null

        override suspend fun produce(request: BreakRequest): BreakArtifact {
            produceCount++
            failWith?.let { throw it }
            return BreakArtifact(
                filePath = wavFile(),
                transcript = "DJ line ${request.segment}",
                segmentType = request.segment,
                personaName = request.persona.name,
                durationSec = 3f,
                llmModel = "m",
                llmKeyId = "k",
                ttsModel = "t",
                ttsKeyId = "k",
                llmMs = 1,
                ttsMs = 1,
                dspMs = 1,
            )
        }
    }

    private class FakeFallbacks : FallbackSource {
        override suspend fun random() =
            BreakArtifact(
                filePath = wavFile(),
                transcript = "offline",
                segmentType = SegmentType.OFFLINE_FALLBACK,
                personaName = "Cave FM",
                durationSec = 2f,
                llmModel = "offline",
                llmKeyId = "offline",
                ttsModel = "offline",
                ttsKeyId = "offline",
                llmMs = 0,
                ttsMs = 0,
                dspMs = 0,
            )
    }

    private class FakeShoutouts : ShoutoutSource {
        val pending = mutableListOf<ShoutoutItem>()
        val consumed = mutableListOf<Long>()

        override suspend fun pending() = pending.toList()

        override suspend fun consume(id: Long) {
            consumed.add(id)
        }
    }

    private class FakeLogDao : BroadcastLogDao {
        val inserted = mutableListOf<BroadcastLogEntity>()

        override suspend fun insert(entry: BroadcastLogEntity): Long {
            inserted.add(entry)
            return inserted.size.toLong()
        }

        override fun recent(limit: Int): Flow<List<BroadcastLogEntity>> = MutableStateFlow(inserted.takeLast(limit))

        override suspend fun pruneOlderThan(cutoffEpochMs: Long): Int = 0

        override suspend fun count(): Int = inserted.size
    }

    private class FakePlayer : AudioPlayer {
        val plays = mutableListOf<Pair<Int, Int>>()

        override suspend fun play(
            pcm: FloatArray,
            sampleRate: Int,
        ): PlaybackResult {
            plays.add(pcm.size to sampleRate)
            return PlaybackResult(pcm.size / sampleRate.toFloat(), 0.5f, true)
        }

        override val rmsLevel = MutableSharedFlow<Float>()
    }

    private class Harness(
        val music: FakeMusic = FakeMusic(),
        val context: FakeContext = FakeContext(),
        val breaks: FakeBreaks = FakeBreaks(),
        val fallbacks: FallbackSource = FakeFallbacks(),
        val shoutouts: FakeShoutouts = FakeShoutouts(),
        val log: FakeLogDao = FakeLogDao(),
        val player: FakePlayer = FakePlayer(),
        val clock: FakeClock = FakeClock(),
        val personas: List<DjPersona> = listOf(TestFixtures.persona("Static", 7, 15)),
    ) {
        val settingsRepo = SettingsRepository(FakeKeyValueStore())
        lateinit var director: RadioDirector

        fun attach(scope: kotlinx.coroutines.CoroutineScope) {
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
                )
        }
    }

    @Test
    fun ignoresTracksShorterThan75Seconds() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.track = TestFixtures.track(durationMs = 60_000, progressMs = 50_000)
            h.director.pollOnce()
            runCurrent()
            assertNull(h.director.state.value.armed)
            assertEquals(0, h.breaks.produceCount)
        }

    @Test
    fun preGenFiresExactlyOnceAt65Percent() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000) // 66.7%
            h.director.pollOnce()
            assertEquals(DirectorPhase.PRE_GENERATING, h.director.state.value.phase)
            runCurrent()
            assertEquals(DirectorPhase.ARMED, h.director.state.value.phase)
            assertNotNull(h.director.state.value.armed)
            // Same track polled again: never double-fires.
            h.director.pollOnce()
            runCurrent()
            assertEquals(1, h.breaks.produceCount)
            assertEquals(DirectorPhase.ARMED, h.director.state.value.phase)
        }

    @Test
    fun armedBreakFiresOnTrackTransition() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.director.seedFormatClock(FormatClockState(tracksSinceStinger = 2))
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000)
            h.director.pollOnce()
            runCurrent()
            h.music.track = TestFixtures.track(id = "t2", durationMs = 240_000, progressMs = 0)
            h.director.pollOnce()
            runCurrent()
            assertEquals(1, h.player.plays.size)
            assertEquals(DirectorPhase.MONITORING, h.director.state.value.phase)
            assertNull(h.director.state.value.armed)
            assertEquals(1, h.log.inserted.size)
            assertEquals(SegmentType.STINGER.name, h.log.inserted[0].segmentType)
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
    fun shiftHandoverSwitchesPlaylistAndArmsHandover() =
        runTest {
            val static = TestFixtures.persona("Static", 7, 15).copy(assignedPlaylistUri = "spotify:playlist:morning")
            val echo = TestFixtures.persona("Echo", 23, 7).copy(assignedPlaylistUri = "spotify:playlist:night")
            val h = Harness(personas = listOf(static, echo))
            h.attach(this)
            // 10:00 Athens (UTC+2) -> Static on air.
            h.clock.set(
                java.time.Instant
                    .parse("2025-01-15T08:00:00Z")
                    .toEpochMilli(),
            )
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 10_000)
            h.director.pollOnce()
            assertEquals(
                "Static",
                h.director.state.value.activePersona
                    ?.name,
            )
            // 23:30 Athens -> Echo takes over.
            h.clock.set(
                java.time.Instant
                    .parse("2025-01-15T21:30:00Z")
                    .toEpochMilli(),
            )
            h.director.pollOnce()
            runCurrent()
            assertEquals(
                "Echo",
                h.director.state.value.activePersona
                    ?.name,
            )
            assertTrue("playlist not switched: ${h.music.contextsPlayed}", h.music.contextsPlayed.contains("spotify:playlist:night"))
            assertEquals(
                SegmentType.SHIFT_HANDOVER,
                h.director.state.value.armed
                    ?.segmentType,
            )
        }

    @Test
    fun shoutoutQueueTriggersShoutoutSegmentAndConsumes() =
        runTest {
            val h = Harness()
            h.attach(this)
            h.shoutouts.pending.add(ShoutoutItem(id = 7, sender = "Nikos", message = "Γεια από Περιστέρι"))
            h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, progressMs = 160_000)
            h.director.pollOnce()
            runCurrent()
            assertEquals(
                SegmentType.LISTENER_SHOUTOUT,
                h.director.state.value.armed
                    ?.segmentType,
            )
            assertEquals(
                7L,
                h.director.state.value.armed
                    ?.shoutoutId,
            )
            // Fire on transition.
            h.music.track = TestFixtures.track(id = "t2", durationMs = 240_000, progressMs = 0)
            h.director.pollOnce()
            runCurrent()
            assertEquals(listOf(7L), h.shoutouts.consumed)
        }
}

private fun wavFile(): String {
    val f = File.createTempFile("break", ".wav")
    f.deleteOnExit()
    f.writeBytes(WavCodec.encode(shortArrayOf(0, 1000, -1000), 24000))
    return f.path
}
