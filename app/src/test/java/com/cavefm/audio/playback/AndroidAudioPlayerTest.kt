package com.cavefm.audio.playback

import com.cavefm.domain.model.AudioDuckMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidAudioPlayerTest {
    private class FakeFocus : FocusController {
        var requests = 0
        var abandons = 0
        var grant = true

        override fun requestDuckFocus(): Boolean {
            requests++
            return grant
        }

        override fun abandonFocus() {
            abandons++
        }
    }

    private class FakeSink(
        private val throwOnWrite: Boolean = false,
        private val onWrite: () -> Unit = {},
    ) : PcmSink {
        var writes = 0
        var drains = 0
        var stops = 0
        var releases = 0

        override fun write(samples: ShortArray) {
            writes++
            onWrite()
            if (throwOnWrite) throw IllegalStateException("AudioTrack died")
        }

        override fun drain() {
            drains++
        }

        override fun stop() {
            stops++
        }

        override fun release() {
            releases++
        }
    }

    private class ThrowingSinkFactory(
        private val throwOnWrite: Boolean,
        private val onWrite: () -> Unit = {},
    ) : PcmSinkFactory {
        lateinit var last: FakeSink

        override fun create(
            sampleRate: Int,
            stereo: Boolean,
        ): PcmSink {
            last = FakeSink(throwOnWrite, onWrite)
            return last
        }
    }

    private class FakeMusic : MusicControl {
        var pauses = 0
        var resumes = 0

        override suspend fun pause() {
            pauses++
        }

        override suspend fun resume() {
            resumes++
        }
    }

    private val pcm = FloatArray(4800) { 0.5f }

    @Test
    fun duckModeRequestsFocusAndAbandonsInFinallyEvenWhenTrackThrows() =
        runTest {
            val focus = FakeFocus()
            val factory = ThrowingSinkFactory(throwOnWrite = true)
            val player = AndroidAudioPlayer(focus, factory, duckMode = AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK)
            val result = player.play(pcm, 24000)
            assertFalse(result.success)
            assertEquals(1, focus.requests)
            assertEquals("focus must be abandoned even on failure", 1, focus.abandons)
            assertEquals(1, factory.last.releases)
        }

    @Test
    fun duckModeAbandonsFocusAndReleasesOnCoroutineCancellation() =
        runTest {
            val focus = FakeFocus()
            val factory = ThrowingSinkFactory(throwOnWrite = false)
            var cancelled = false
            val player =
                AndroidAudioPlayer(
                    focus = focus,
                    sinkFactory = factory,
                    duckMode = AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK,
                    sleeper = { throw CancellationException("User tapped STOP STATION") },
                )
            val job =
                launch {
                    try {
                        player.play(pcm, 24000)
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                }
            runCurrent()
            job.cancelAndJoin()
            assertTrue("CancellationException must propagate", cancelled)
            assertEquals(1, focus.requests)
            assertEquals("Focus must be abandoned on cancellation", 1, focus.abandons)
        }

    @Test
    fun pauseResumeModeAlwaysResumesSpotifyInFinally() =
        runTest {
            val music = FakeMusic()
            val factory = ThrowingSinkFactory(throwOnWrite = true)
            val player =
                AndroidAudioPlayer(
                    focus = FakeFocus(),
                    sinkFactory = factory,
                    music = music,
                    duckMode = AudioDuckMode.PAUSE_RESUME_WITH_BED,
                )
            val result = player.play(pcm, 24000)
            assertFalse(result.success)
            assertEquals(1, music.pauses)
            assertEquals("spotify must resume even on failure", 1, music.resumes)
        }

    @Test
    fun concurrentDirectPausesOnlyWhenRequiresPauseIsTrue() =
        runTest {
            val focus = FakeFocus()
            val music = FakeMusic()
            val player =
                AndroidAudioPlayer(
                    focus = focus,
                    sinkFactory = ThrowingSinkFactory(false),
                    music = music,
                    duckMode = AudioDuckMode.CONCURRENT_DIRECT,
                )
            assertTrue(player.play(pcm, 24000, requiresPause = false).success)
            assertEquals(0, focus.requests)
            assertEquals(0, music.pauses)

            assertTrue(player.play(pcm, 24000, requiresPause = true).success)
            assertEquals(1, music.pauses)
            assertEquals(1, music.resumes)
        }

    @Test
    fun rmsMeterEmitsBoundedLevelsAndResetsToZeroInFinally() =
        runTest {
            val factory = ThrowingSinkFactory(false)
            val player = AndroidAudioPlayer(FakeFocus(), factory)
            val levels = mutableListOf<Float>()
            val job = launch { player.rmsLevel.toList(levels) }
            runCurrent()
            player.play(pcm, 24000)
            runCurrent()
            job.cancel()
            assertTrue("RMS meter emitted nothing", levels.isNotEmpty())
            assertTrue(levels.all { it in 0f..1f })
            assertTrue(levels.any { it > 0.3f })
            assertEquals("Meter must reset to 0f in finally", 0f, levels.last(), 0.0001f)
        }

    @Test
    fun stopActiveStopsRunningSinkOnBecomingNoisy() =
        runTest {
            lateinit var player: AndroidAudioPlayer
            val factory = ThrowingSinkFactory(false, onWrite = { player.stopActive() })
            player = AndroidAudioPlayer(FakeFocus(), factory)
            assertFalse(player.play(pcm, 24000).success)
            assertTrue("stopActive must invoke sink.stop()", factory.last.stops >= 1)
        }

    @Test
    fun normalPlaybackCallsDrainInsteadOfAbortFlush() =
        runTest {
            val factory = ThrowingSinkFactory(false)
            val player = AndroidAudioPlayer(FakeFocus(), factory, sleeper = {})
            assertTrue(player.play(pcm, 24000).success)
            assertEquals("must drain audio buffer cleanly before release", 1, factory.last.drains)
            assertEquals("must NOT abort/flush on normal completion", 0, factory.last.stops)
        }
}
