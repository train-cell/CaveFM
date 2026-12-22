package com.cavefm.music

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LocalAudioTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mimeType: String,
)

@Serializable
private data class LocalFolderState(
    val treeUri: String = "",
    val currentIndex: Int = 0,
    val allowsAiMetadata: Boolean = false,
)

/**
 * Local SAF audio folder source (`FEA-07` / `A25`): plays MP3/FLAC/OGG/WAV files
 * completely offline in airplane mode, persists tree URI & track index across
 * restarts, and handles revoked SAF permissions gracefully.
 */
class LocalFolderMusicSource(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val permissionCheck: (String) -> Boolean,
    private val folderScanner: (String) -> List<LocalAudioTrack>,
    private val lazyScan: Boolean = false,
) : MusicSource {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var folderState: LocalFolderState = loadState()

    @Volatile private var tracks: List<LocalAudioTrack> = emptyList()
    private var trackStartedAtMs: Long = clock.epochMillis()

    @Volatile private var playing: Boolean = true

    @Volatile private var position: Long? = null

    fun reportPlayback(
        ms: Long?,
        active: Boolean,
    ) {
        position = ms
        playing = active
    }

    var permissionRevoked: Boolean = false
        private set

    override val type: MusicSourceType = MusicSourceType.LOCAL_FOLDER
    override val capabilities: SourceCapabilities
        get() =
            SourceCapabilities(
                canBrowsePlaylists = false,
                canControlPlayback = true,
                canQueue = true,
                allowsAiMetadata = folderState.allowsAiMetadata,
            )

    init {
        if (!lazyScan && folderState.treeUri.isNotBlank()) refreshCatalog()
    }

    @Synchronized fun selectFolder(
        treeUri: String,
        allowsAiMetadata: Boolean = false,
    ) {
        repeating = false
        folderState = LocalFolderState(treeUri = treeUri, currentIndex = 0, allowsAiMetadata = allowsAiMetadata)
        persistState()
        refreshCatalog()
    }

    fun setAllowsAiMetadata(allowed: Boolean) {
        folderState = folderState.copy(allowsAiMetadata = allowed)
        persistState()
    }

    @Synchronized fun refreshCatalog() {
        order = emptyList()
        val uri = folderState.treeUri
        if (uri.isBlank()) {
            tracks = emptyList()
            return
        }
        if (!permissionCheck(uri)) {
            permissionRevoked = true
            tracks = emptyList()
            return
        }
        permissionRevoked = false
        tracks = folderScanner(uri).filter { isSupportedAudio(it.mimeType) }
        if (tracks.isNotEmpty() && folderState.currentIndex !in tracks.indices) {
            folderState = folderState.copy(currentIndex = 0)
            persistState()
        }
        trackStartedAtMs = clock.epochMillis()
    }

    @Volatile private var order: List<Int> = emptyList()

    @Volatile private var repeating = false
    val repeatOne get() = repeating

    @Synchronized fun setShuffle(enabled: Boolean) {
        val current = folderState.currentIndex
        order = if (enabled && tracks.size > 1)listOf(current) + (tracks.indices - current).shuffled() else emptyList()
    }

    fun setRepeatOne(enabled: Boolean) {
        repeating = enabled
    }

    private fun adjacent(step: Int): Int {
        val sequence = order
        val current = folderState.currentIndex
        if (sequence.isEmpty())return Math.floorMod(current + step, tracks.size)
        return sequence[Math.floorMod(sequence.indexOf(current) + step, sequence.size)]
    }

    fun advanceNext() = move(1)

    fun advancePrevious() = move(-1)

    @Synchronized private fun move(step: Int): LocalAudioTrack? {
        if (tracks.isEmpty()) return null
        val nextIndex = adjacent(step)
        folderState = folderState.copy(currentIndex = nextIndex)
        position = null
        trackStartedAtMs = clock.epochMillis()
        persistState()
        return tracks[nextIndex]
    }

    fun pause() {
        playing = false
    }

    fun resume() {
        playing = true
    }

    override suspend fun state(): TrackInfo? {
        val uri = folderState.treeUri
        if (uri.isBlank()) return null
        if (!permissionCheck(uri)) {
            permissionRevoked = true
            tracks = emptyList()
            return null
        }
        if (tracks.isEmpty()) refreshCatalog()
        val item = tracks.getOrNull(folderState.currentIndex) ?: return null
        val elapsed = (clock.epochMillis() - trackStartedAtMs).coerceIn(0L, item.durationMs.coerceAtLeast(1L))
        return TrackInfo(
            id = item.uri,
            name = item.title,
            artist = item.artist,
            durationMs = item.durationMs,
            progressMs = position ?: elapsed,
            isPlaying = playing,
            shuffle = order.isNotEmpty(),
            repeatMode = if (repeatOne)"track" else "context",
            contextUri = folderState.treeUri,
        )
    }

    override suspend fun nextInQueue(): TrackInfo? =
        synchronized(this) {
            if (tracks.size < 2) return null
            val next = tracks[if (repeatOne)folderState.currentIndex else adjacent(1)]
            return TrackInfo(
                id = next.uri,
                name = next.title,
                artist = next.artist,
                durationMs = next.durationMs,
                progressMs = 0L,
                isPlaying = false,
                contextUri = folderState.treeUri,
            )
        }

    override suspend fun playContext(uri: String?): Boolean {
        if (!uri.isNullOrBlank() && uri != folderState.treeUri) {
            selectFolder(uri, folderState.allowsAiMetadata)
        }
        playing = true
        return tracks.isNotEmpty()
    }

    private fun loadState(): LocalFolderState =
        runCatching {
            val raw = store.getString(KEY) ?: return LocalFolderState()
            json.decodeFromString(LocalFolderState.serializer(), raw)
        }.getOrDefault(LocalFolderState())

    private fun persistState() {
        store.putString(KEY, json.encodeToString(LocalFolderState.serializer(), folderState))
    }

    companion object {
        const val KEY = "local_folder_music_state_v1"
        private val SUPPORTED_MIMES = setOf("audio/mpeg", "audio/flac", "audio/ogg", "audio/wav", "audio/x-wav", "audio/mp4")

        fun isSupportedAudio(mimeType: String): Boolean = mimeType.lowercase() in SUPPORTED_MIMES
    }
}
