package com.cavefm.audio.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class StationOutputTest {
    @Test fun delayedChannelCarriesAcrossWritesAndFlushesOnlyOnDrain() {
        val audio = mutableListOf<Short>()
        val sink =
            object : PcmSink {
                override fun write(samples: ShortArray) {
                    audio.addAll(samples.toList())
                }

                override fun release() = Unit
            }
        val stream = StereoOutput(sink, 24000, true)
        stream.write(ShortArray(200) { if (it == 1)1000 else 0 })
        stream.write(ShortArray(200))
        stream.drain()
        assertEquals((800 + 576) * 2, audio.size)
        assertEquals(1000, audio[4].toInt())
        assertEquals(1000, audio[4 + 2 * 576 + 1].toInt())
    }
}
