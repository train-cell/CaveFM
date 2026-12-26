package com.cavefm.domain.model

/** Live Spotify playback state as seen by the Radio Director. */
data class TrackInfo(
    val id: String,
    val name: String,
    val artist: String,
    val albumArtUrl: String? = null,
    val durationMs: Long = 0,
    val progressMs: Long = 0,
    val isPlaying: Boolean = false,
    val contextUri: String? = null,
    val shuffle: Boolean? = null,
    val repeatMode: String? = null,
) {
    val progressRatio: Float
        get() = if (durationMs <= 0) 0f else (progressMs.toFloat() / durationMs).coerceIn(0f, 1f)

    val displayName: String get() = "$name — $artist"
}

/** A user playlist shown in the in-app Spotify Playlist Picker. */
data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val owner: String,
    val trackCount: Int,
    val uri: String,
    val imageUrl: String? = null,
)

/** Radio Director state machine phases. */
enum class DirectorPhase { STOPPED, MONITORING, PRE_GENERATING, ARMED, ON_AIR }

/** A pre-generated break armed and waiting for the next track transition. */
data class ArmedBreak(
    val armedForTrackId: String,
    val breakId: String = "",
    val targetUri: String? = null,
    val segmentType: SegmentType,
    val filePath: String,
    val transcript: String,
    val personaName: String,
    val llmModel: String,
    val ttsModel: String,
    val llmKeyId: String,
    val ttsKeyId: String,
    val llmMs: Long,
    val ttsMs: Long,
    val dspMs: Long,
    val durationSec: Float,
    val shoutoutId: Long? = null,
    val newsTitle: String? = null,
    val prevTrackName: String? = null,
    val avoidSummary: String? = null,
)

/** A listener shoutout/roast queued from the On-Air console. */
data class ShoutoutItem(
    val id: Long = 0,
    val sender: String,
    val message: String,
    val requestedTrackUri: String? = null,
    val createdAtEpochMs: Long = 0,
    val consumed: Boolean = false,
    // NEW-14: optional air window [start, end) in station-zone epoch millis.
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    // FIX-02: distinguishes automatic track-dedication text from explicit listener text.
    val isAutoDedication: Boolean = false,
    // NEW-15: whether host/guest explicitly consented to send this text to external AI providers.
    val allowAiProvider: Boolean = true,
    // FIX-21: optional client correlation ID for idempotent remote retries.
    val requestId: String? = null,
) {
    companion object {
        const val MAX_MESSAGE_CHARS = 240
    }
}
