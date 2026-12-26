package com.cavefm.music

import android.content.Context
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.di.RadioGraph
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType

/**
 * FIX-07: Demo signature clips synchronized with Director speaking state via
 * real player callbacks, kept strictly outside live telemetry & shoutout queues.
 */
object DemoIdent {
    private val clipMeta =
        mapOf(
            "static" to ("Static" to "Cave FM 108.8 — demo shift online. Zero keys, zero network."),
            "vex" to ("Vex" to "Vex on the mic — rolling straight into the next demo tape."),
            "echo" to ("Echo" to "Echo on the late shift — ready whenever you connect your music."),
        )

    suspend fun play(
        context: Context,
        graph: RadioGraph,
        name: String,
    ) {
        val wav = context.assets.open("demo/$name.wav").use { WavCodec.decode(it.readBytes()) }
        val state = graph.director.state.value
        if (state.muted || state.outputLost || state.phase == DirectorPhase.STOPPED) return
        val (djName, quote) = clipMeta[name] ?: ("Cave FM" to "Cave FM 108.8 Demo")
        val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
        val cue =
            ArmedBreak(
                armedForTrackId = state.currentTrack?.id.orEmpty(),
                breakId = "demo_$name",
                segmentType = SegmentType.STINGER,
                filePath = "",
                transcript = quote,
                personaName = djName,
                llmModel = "demo",
                ttsModel = "demo",
                llmKeyId = "demo",
                ttsKeyId = "demo",
                llmMs = 0L,
                ttsMs = 0L,
                dspMs = 0L,
                durationSec = wav.durationSec,
            )
        graph.director.setDemoSpeaking(cue)
        try {
            graph.player.play(pcm, wav.sampleRate)
        } finally {
            graph.director.setDemoSpeaking(null)
        }
    }
}
