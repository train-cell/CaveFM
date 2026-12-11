package com.cavefm.audio.playback

import kotlinx.coroutines.flow.Flow

data class PlaybackResult(
    val durationSec: Float,
    val peak: Float,
    val success: Boolean,
    val errorMessage: String? = null,
    val underruns: Int? = null,
)

/** Seam so the On-Air UI and tests can observe the live voice meter. */
interface AudioPlayer {
    suspend fun play(
        pcm: FloatArray,
        sampleRate: Int,
        requiresPause: Boolean = false,
    ): PlaybackResult

    /** Immediately interrupts any active playback (e.g. BT disconnect / Becoming Noisy). */
    fun stopActive() {}

    val rmsLevel: Flow<Float>
}
