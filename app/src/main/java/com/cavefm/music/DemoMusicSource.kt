package com.cavefm.music

import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.sin

data class DemoVoiceClip(
    val id: String,
    val personaName: String,
    val transcript: String,
    val samples: FloatArray,
    val sampleRate: Int = 24_000,
)

/**
 * Zero-network, zero-key 60-second Instant Demo source (`FEA-06` / `A04`).
 * Synthesizes royalty-free musical bed + 3 distinct station signatures so a new
 * listener hears CaveFM end-to-end in under 5 seconds without any API key or login.
 */
class DemoMusicSource(
    private val clock: TimeProvider,
) : MusicSource {
    override val type: MusicSourceType = MusicSourceType.DEMO
    override val capabilities: SourceCapabilities =
        SourceCapabilities(
            canBrowsePlaylists = false,
            canControlPlayback = true,
            canQueue = false,
            allowsAiMetadata = true,
        )

    private var startedAtMs: Long? = null
    private var paused: Boolean = false

    // FIX-07: reactive completion so the UI can offer replay/connect instead of
    // waiting on an inactive source.
    private val _completed = kotlinx.coroutines.flow.MutableStateFlow(false)
    val completed: kotlinx.coroutines.flow.StateFlow<Boolean> = _completed.asStateFlow()

    val isRunning: Boolean get() = startedAtMs != null && !isCompleted
    val isCompleted: Boolean
        get() {
            val start = startedAtMs ?: return false
            return clock.epochMillis() - start >= DEMO_TOTAL_MS
        }

    fun start() {
        startedAtMs = clock.epochMillis()
        paused = false
        _completed.value = false
    }

    fun markCompleted() {
        _completed.value = true
    }

    fun remainingSeconds(): Int {
        val start = startedAtMs ?: return 0
        val rem = (DEMO_TOTAL_MS - (clock.epochMillis() - start)).coerceAtLeast(0L)
        return ((rem + 999L) / 1000L).toInt()
    }

    fun stop() {
        startedAtMs = null
        paused = false
    }

    override suspend fun state(): TrackInfo? {
        val start = startedAtMs ?: return null
        val elapsed = (clock.epochMillis() - start).coerceAtLeast(0L)
        if (elapsed >= DEMO_TOTAL_MS) {
            _completed.value = true
            return DEMO_TRACKS.last().copy(progressMs = DEMO_TRACKS.last().durationMs, isPlaying = false)
        }
        return if (elapsed < TRANSITION_MS) {
            DEMO_TRACKS[0].copy(progressMs = elapsed, isPlaying = !paused)
        } else {
            DEMO_TRACKS[1].copy(progressMs = elapsed - TRANSITION_MS, isPlaying = !paused)
        }
    }

    override suspend fun nextInQueue(): TrackInfo? {
        val start = startedAtMs ?: return DEMO_TRACKS[1]
        val elapsed = (clock.epochMillis() - start).coerceAtLeast(0L)
        return if (elapsed < TRANSITION_MS) DEMO_TRACKS[1] else null
    }

    override suspend fun playContext(uri: String?): Boolean {
        if (startedAtMs == null) start()
        paused = false
        return true
    }

    override fun close() {
        stop()
    }

    /** Generates 3 distinct original station voice/ident clips offline (zero external files). */
    fun generateDemoVoiceClips(): List<DemoVoiceClip> =
        listOf(
            DemoVoiceClip(
                id = "demo_static",
                personaName = "Static",
                transcript = "Cave FM 108.8 — underground demo shift online. Zero algorithms, zero ads.",
                samples = synthSignatureTone(baseHz = 146.83, harmonicHz = 220.0, durationSec = 2.0f),
            ),
            DemoVoiceClip(
                id = "demo_vex",
                personaName = "Vex",
                transcript = "Vex on the mic — switching straight into the next midnight tape.",
                samples = synthSignatureTone(baseHz = 196.00, harmonicHz = 293.66, durationSec = 2.0f),
            ),
            DemoVoiceClip(
                id = "demo_echo",
                personaName = "Echo",
                transcript = "Echo on the late shift — for everyone still awake after the last bus.",
                samples = synthSignatureTone(baseHz = 110.00, harmonicHz = 164.81, durationSec = 2.0f),
            ),
        )

    /** Royalty-free 5-second procedural chord loop for instant offline preview playback. */
    fun generateSynthLoop(durationSec: Float = 5.0f): FloatArray =
        synthSignatureTone(baseHz = 130.81, harmonicHz = 196.0, durationSec = durationSec)

    private fun synthSignatureTone(
        baseHz: Double,
        harmonicHz: Double,
        durationSec: Float,
    ): FloatArray {
        val rate = 24_000
        val n = (rate * durationSec).toInt().coerceAtLeast(rate)
        val fade = rate / 10
        return FloatArray(n) { i ->
            val t = i.toDouble() / rate
            val env =
                when {
                    i < fade -> i.toFloat() / fade
                    i > n - fade -> (n - i).toFloat() / fade
                    else -> 1f
                }
            val wave = 0.25 * sin(2 * PI * baseHz * t) + 0.15 * sin(2 * PI * harmonicHz * t)
            (wave * env).toFloat()
        }
    }

    companion object {
        const val TRANSITION_MS = 25_000L
        const val DEMO_TOTAL_MS = 60_000L

        val DEMO_TRACKS =
            listOf(
                TrackInfo(
                    id = "demo_track_1",
                    name = "Κάτω απ’ την πόλη",
                    artist = "Νυχτερινή Γραμμή",
                    durationMs = TRANSITION_MS,
                    progressMs = 0L,
                    isPlaying = true,
                ),
                TrackInfo(
                    id = "demo_track_2",
                    name = "Βόλτα στη βροχή",
                    artist = "Cave Sessions",
                    durationMs = DEMO_TOTAL_MS - TRANSITION_MS,
                    progressMs = 0L,
                    isPlaying = false,
                ),
            )
    }
}
