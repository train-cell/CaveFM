package com.cavefm.music

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.radio.BroadcastScheduleController
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

class SourceRuntimeTest {
    @Test fun demoShipsThreePlayableSpokenClips() {
        val files = File("src/main/assets/demo")
        val samples =
            listOf("static", "vex", "echo").map {
                val wav = WavCodec.decode(File(files, "$it.wav").readBytes())
                assertEquals(24000, wav.sampleRate)
                assertTrue(wav.samples.size in 48000..240000)
                assertTrue(wav.samples.toSet().size > 1000)
                wav.samples.contentHashCode()
            }
        assertEquals(3, samples.distinct().size)
    }

    @Test fun timedQuietSurvivesProcessRestartAndExpires() {
        val clock = FakeClock()
        val store = FakeKeyValueStore()

        fun timer() = BroadcastScheduleController(store, clock, ZoneId.of("UTC"))
        timer().startMusicOnly(15)
        assertEquals(900L, timer().musicOnlyRemainingSec())
        clock.advanceBy(900001L)
        assertEquals(0L, timer().musicOnlyRemainingSec())
        timer().startMusicOnly(30)
        timer().cancelMusicOnly()
        assertEquals(0L, timer().musicOnlyRemainingSec())
    }
}
