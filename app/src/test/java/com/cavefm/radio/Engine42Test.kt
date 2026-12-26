package com.cavefm.radio

import com.cavefm.data.db.BreakEvent
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.BreakMusicControl
import com.cavefm.music.DemoMusicSource
import com.cavefm.music.IcyStreamMusicSource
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** FIX-07 (Demo), FIX-08 (Pending transitions), FIX-15 (BT pause), FIX-16 (ICY), NEW-05 (Music-only tracks). */
@OptIn(ExperimentalCoroutinesApi::class)
class Engine42Test {
    @Test
    fun fix07_demoRejectsManualTriggersTracksSpeakingAndCompletion() =
        runTest {
            val clock = FakeClock()
            val demo = DemoMusicSource(clock)
            val cfg = SettingsRepository(FakeKeyValueStore()).apply { update { it.copy(musicSource = "DEMO") } }
            val audio = FakeAudioPlayer()
            val queue = FakeShoutoutSource().apply { pending.add(ShoutoutItem(id = 1, sender = "A", message = "Hi")) }
            val director =
                RadioDirector(
                    demo,
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                    FakeContextProvider(),
                    FakeBreakFactory(),
                    FakeFallbackSource(),
                    queue,
                    FakeBroadcastLogDao(),
                    audio,
                    cfg,
                    clock,
                    this,
                )
            demo.start()
            assertEquals(60, demo.remainingSeconds())
            director.start()
            director.forceBreak()
            director.dropStinger()
            director.playSkit()
            runCurrent()
            assertEquals(0, audio.plays.size)
            assertEquals(1, queue.pending.size)

            val demoCue =
                ArmedBreak(
                    armedForTrackId = "demo_1",
                    segmentType = SegmentType.STINGER,
                    filePath = "",
                    transcript = "Demo line",
                    personaName = "Static",
                    llmModel = "demo",
                    ttsModel = "demo",
                    ttsKeyId = "demo",
                    llmKeyId = "demo",
                    llmMs = 0,
                    ttsMs = 0,
                    dspMs = 0,
                    durationSec = 2f,
                )
            director.setDemoSpeaking(demoCue)
            assertEquals(DirectorPhase.ON_AIR, director.state.value.phase)
            director.setDemoSpeaking(null)
            assertEquals(DirectorPhase.MONITORING, director.state.value.phase)

            clock.advanceBy(61_000L)
            demo.state()
            assertTrue(demo.completed.value)
            director.stop()
        }

    @Test
    fun fix08_pendingTransitionConfirmedAndReplacedCleanly() =
        runTest {
            val clock = FakeClock()
            val music = FakeMusicSource()
            val audio = FakeAudioPlayer()
            val events = mutableMapOf<String, BreakEvent>()
            val stats = TelemetryCollector(onEvent = { events[it.breakId] = it })
            val queue = FakeShoutoutSource().apply { pending.add(ShoutoutItem(id = 7, sender = "N", message = "Hello")) }
            val director =
                RadioDirector(
                    music,
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                    FakeContextProvider(),
                    FakeBreakFactory(),
                    FakeFallbackSource(),
                    queue,
                    FakeBroadcastLogDao(),
                    audio,
                    SettingsRepository(FakeKeyValueStore()),
                    clock,
                    this,
                    telemetry = stats,
                )
            music.track = TestFixtures.track("A", progressMs = 170_000L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            music.track = TestFixtures.track("B", progressMs = 0L, isPlaying = false)
            director.pollOnce()
            runCurrent()
            assertEquals(DirectorPhase.ARMED, director.state.value.phase)
            music.track = TestFixtures.track("B", progressMs = 1000L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            assertEquals(1, audio.plays.size)
            assertEquals("aired", events.values.single().status)

            queue.pending.add(ShoutoutItem(id = 8, sender = "E", message = "Second"))
            music.track = TestFixtures.track("A2", progressMs = 170_000L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            music.track = TestFixtures.track("B2", progressMs = 0L, isPlaying = false)
            director.pollOnce()
            runCurrent()
            music.track = TestFixtures.track("C2", progressMs = 500L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            assertEquals(1, audio.plays.size)
        }

    @Test
    fun fix15_and_new05_breakMusicControlAndWholeTrackQuiet() =
        runTest {
            var gen = 1L
            var playing = false
            var resumed = 0
            val ctrl = BreakMusicControl({ gen }, { playing }, { resumed++ })
            ctrl.pause()
            ctrl.resume()
            assertEquals(0, resumed)
            playing = true
            ctrl.pause()
            gen = 2L
            ctrl.resume()
            assertEquals(0, resumed)

            val sched = BroadcastScheduleController(FakeKeyValueStore(), FakeClock(), ZoneId.of("Europe/Athens"))
            sched.startMusicOnlyTracks(3)
            sched.consumeTrackFinished()
            sched.consumeTrackFinished()
            assertEquals(1, sched.musicOnlyTracksState.value)
            assertTrue(sched.isVoiceSuppressed(StationSettings()))
            sched.consumeTrackFinished()
            assertEquals(0, sched.musicOnlyTracksState.value)
            assertFalse(sched.isVoiceSuppressed(StationSettings()))
        }

    @Test
    fun fix16_icyTimedCadencePausesCorrectlyAndClearsStaleMetadataOnError() =
        runTest {
            val clock = FakeClock()
            val icy = IcyStreamMusicSource(OkHttpClient(), { "https://radio.example/live" }, clock = clock)
            icy.reportPlayerState(playing = true, buffering = false, error = false)
            assertNotNull(icy.state())
            icy.reportPlayerState(playing = false, buffering = false, error = true)
            assertNull(icy.state())

            val audio = FakeAudioPlayer()
            var liveTrack: TrackInfo? = TrackInfo("icy1", "Live Set", "Cave", durationMs = 0L, progressMs = 0L, isPlaying = true)
            val icySrc =
                object : MusicSource {
                    override val type = MusicSourceType.ICY_STREAM
                    override val capabilities = SourceCapabilities(false, false, false, true, hasKnownDuration = false)

                    override suspend fun state() = liveTrack

                    override suspend fun nextInQueue(): TrackInfo? = null

                    override suspend fun playContext(uri: String?) = false

                    override fun close() {}
                }
            val director =
                RadioDirector(
                    icySrc,
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                    FakeContextProvider(),
                    FakeBreakFactory(),
                    FakeFallbackSource(),
                    FakeShoutoutSource(),
                    FakeBroadcastLogDao(),
                    audio,
                    SettingsRepository(FakeKeyValueStore()),
                    clock,
                    this,
                )
            director.pollOnce()
            runCurrent()
            liveTrack = liveTrack!!.copy(isPlaying = false)
            repeat(15) {
                clock.advanceBy(60_000L)
                director.pollOnce()
                runCurrent()
            }
            assertEquals(0, audio.plays.size)

            liveTrack = liveTrack!!.copy(isPlaying = true)
            director.pollOnce()
            repeat(6) {
                clock.advanceBy(60_000L)
                director.pollOnce()
                runCurrent()
            }
            assertEquals(1, audio.plays.size)
            repeat(5) {
                clock.advanceBy(60_000L)
                director.pollOnce()
                runCurrent()
            }
            assertEquals(2, audio.plays.size)
        }
}
