package com.cavefm.music

import kotlinx.serialization.Serializable

@Serializable
data class LocalAudioTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mimeType: String,
)

@Serializable
internal data class LocalFolderState(
    val treeUri: String = "",
    val currentIndex: Int = 0,
    val allowsAiMetadata: Boolean = false,
)

internal class LocalPlayHistory {
    val trackIds = ArrayDeque<String>()
    val artists = ArrayDeque<String>()

    fun record(track: LocalAudioTrack) {
        if (trackIds.lastOrNull() != track.uri) {
            trackIds.addLast(track.uri)
            while (trackIds.size > 10) trackIds.removeFirst()
        }
        SmartShuffle.normalizedArtist(track.artist)?.let { art ->
            if (artists.lastOrNull() != art) {
                artists.addLast(art)
                while (artists.size > 2) artists.removeFirst()
            }
        }
    }

    fun clear() {
        trackIds.clear()
        artists.clear()
    }
}
