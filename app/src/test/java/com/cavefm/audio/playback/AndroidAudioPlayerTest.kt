package com.cavefm.audio.playback

import com.cavefm.domain.model.AudioDuckMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    ) : PcmSink {
        var writes = 0
        var releases = 0

        override fun write(samples: ShortArray) {
            writes++
            if (throwOnWrite) throw IllegalStateException("AudioTrack died")
        }

        override fun release() {
            releases++
        }
    }

    private class ThrowingSinkFactory(
        private val throwOnWrite: Boolean,
    ) : PcmSinkFactory {
        lateinit var last: FakeSink

        override fun create(
            sampleRate: Int,
            stereo: Boolean,
        ): PcmSink {
            last = FakeSink(throwOnWrite)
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

    private val pcm = FloatArray(2400) { 0.5f }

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
    fun duckModeAbandonsFocusOnSuccessToo() =
        runTest {
            val focus = FakeFocus()
            val factory = ThrowingSinkFactory(throwOnWrite = false)
            val player = AndroidAudioPlayer(focus, factory, duckMode = AudioDuckMode.NATIVE_AUDIO_FOCUS_DUCK)
            val result = player.play(pcm, 24000)
            assertTrue(result.success)
            assertEquals(1, focus.abandons)
            assertTrue(result.peak > 0.4f)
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
    fun concurrentDirectModeNeverTouchesFocus() =
        runTest {
            val focus = FakeFocus()
            val player =
                AndroidAudioPlayer(
                    focus = focus,
                    sinkFactory = ThrowingSinkFactory(false),
                    duckMode = AudioDuckMode.CONCURRENT_DIRECT,
                )
            assertTrue(player.play(pcm, 24000).success)
            assertEquals(0, focus.requests)
            assertEquals(0, focus.abandons)
        }

    @Test
    fun rmsMeterEmitsLevelsDuringPlayback() =
        runTest {
            val player = AndroidAudioPlayer(FakeFocus(), ThrowingSinkFactory(false))
            val levels = mutableListOf<Float>()
            val job = launch { player.rmsLevel.toList(levels) }
            runCurrent() // subscribe before playback emits
            player.play(pcm, 24000)
            runCurrent() // let the collector drain buffered emissions
            job.cancel()
            assertTrue("RMS meter emitted nothing", levels.isNotEmpty())
            assertTrue(levels.all { it >= 0f })
            assertTrue(levels.any { it > 0.3f })
        }
}
