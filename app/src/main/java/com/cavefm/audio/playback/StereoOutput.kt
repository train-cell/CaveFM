package com.cavefm.audio.playback

import com.cavefm.audio.dsp.WavCodec

/** Convert mastered mono chunks only at the device boundary. Keep 12 ms of right-channel history across writes. */
class StereoOutput(
    private val sink: PcmSink,
    private val rate: Int,
    night: Boolean,
) : PcmSink by sink {
    private val history = ShortArray(if (night)576 else 0)
    private var offset = 0

    override fun write(samples: ShortArray) {
        val mono = WavCodec.resample(samples, rate, 48000)
        val output = ShortArray(mono.size * 2)
        mono.forEachIndexed { i, v ->
            output[i * 2] = v
            if (history.isEmpty()) {
                output[i * 2 + 1] = v
            } else {
                output[i * 2 + 1] = history[offset]
                history[offset] = v
                offset = (offset + 1) % history.size
            }
        }
        sink.write(output)
    }

    override fun drain() {
        if (history.isNotEmpty()) {
            val tail = ShortArray(history.size * 2)
            for (i in history.indices)tail[i * 2 + 1] = history[(offset + i) % history.size]
            sink.write(tail)
        }
        sink.drain()
    }
}
