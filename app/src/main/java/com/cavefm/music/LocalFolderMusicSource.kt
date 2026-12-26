package com.cavefm.music

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Local SAF audio folder source (`FEA-07`, NEW-07, NEW-08). */
class LocalFolderMusicSource(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val permissionCheck: (String) -> Boolean,
    private val folderScanner: (String) -> List<LocalAudioTrack>,
    private val lazyScan: Boolean = false,
    private val rng: Random = Random.Default,
) : MusicSource {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var folderState: LocalFolderState = loadState()

    @Volatile private var tracks: List<LocalAudioTrack> = emptyList()
    private val catalogFlow = MutableStateFlow<List<LocalAudioTrack>>(emptyList())
    val catalogState: StateFlow<List<LocalAudioTrack>> = catalogFlow.asStateFlow()

    private val playNextFlow = MutableStateFlow<List<String>>(emptyList())
    val playNextState: StateFlow<List<String>> = playNextFlow.asStateFlow()

    private var trackStartedAtMs: Long = clock.epochMillis()

    @Volatile private var playing: Boolean = true

    @Volatile private var position: Long? = null

    @Volatile private var shuffleEnabled: Boolean = false

    @Volatile private var smartShuffleEnabled: Boolean = false

    @Volatile private var repeating: Boolean = false
    val repeatOne get() = repeating

    private var plannedSmartNext: Int? = null
    private var order: List<Int> = emptyList()
    private val history = LocalPlayHistory()

    var permissionRevoked: Boolean = false
        private set

    override val type: MusicSourceType = MusicSourceType.LOCAL_FOLDER
    override val capabilities: SourceCapabilities
        get() =
            SourceCapabilities(
                canBrowsePlaylists = true,
                canControlPlayback = true,
                canQueue = true,
                allowsAiMetadata = folderState.allowsAiMetadata,
            )

    init {
        if (!lazyScan && folderState.treeUri.isNotBlank()) refreshCatalog()
    }

    fun reportPlayback(
        ms: Long?,
        active: Boolean,
    ) {
        position = ms
        playing = active
    }

    @Synchronized fun selectFolder(
        treeUri: String,
        allowsAiMetadata: Boolean = false,
    ) {
        repeating = false
        playNextFlow.value = emptyList()
        history.clear()
        plannedSmartNext = null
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
        plannedSmartNext = null
        val uri = folderState.treeUri
        if (uri.isBlank()) {
            tracks = emptyList()
            catalogFlow.value = emptyList()
            return
        }
        if (!permissionCheck(uri)) {
            permissionRevoked = true
            tracks = emptyList()
            catalogFlow.value = emptyList()
            return
        }
        permissionRevoked = false
        tracks = folderScanner(uri).filter { isSupportedAudio(it.mimeType) }
        catalogFlow.value = tracks
        if (tracks.isNotEmpty() && folderState.currentIndex !in tracks.indices) {
            folderState = folderState.copy(currentIndex = 0)
            persistState()
        }
        tracks.getOrNull(folderState.currentIndex)?.let(history::record)
        trackStartedAtMs = clock.epochMillis()
    }

    @Synchronized fun queueNext(
        uri: String,
        front: Boolean = false,
    ) {
        val current = playNextFlow.value.filterNot { it == uri }
        playNextFlow.value = if (front) listOf(uri) + current else current + uri
    }

    @Synchronized fun removeFromQueue(uri: String) {
        playNextFlow.value = playNextFlow.value.filterNot { it == uri }
    }

    @Synchronized fun moveQueued(
        uri: String,
        delta: Int,
    ) {
        val list = playNextFlow.value.toMutableList()
        val idx = list.indexOf(uri)
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (idx < 0 || idx == target) return
        list.add(target, list.removeAt(idx))
        playNextFlow.value = list
    }

    @Synchronized fun clearPlayNext() {
        playNextFlow.value = emptyList()
    }

    @Synchronized fun setSmartShuffle(enabled: Boolean) {
        smartShuffleEnabled = enabled
        plannedSmartNext = null
    }

    fun isSmartShuffleEnabled(): Boolean = smartShuffleEnabled

    @Synchronized fun setShuffle(enabled: Boolean) {
        shuffleEnabled = enabled
        plannedSmartNext = null
        val current = folderState.currentIndex
        order =
            if (enabled &&
                !smartShuffleEnabled &&
                tracks.size > 1
            ) {
                listOf(current) + (tracks.indices - current).shuffled(rng)
            } else {
                emptyList()
            }
    }

    fun setRepeatOne(enabled: Boolean) {
        repeating = enabled
    }

    private fun resolveNextIndex(step: Int): Int {
        if (tracks.isEmpty()) return 0
        if (step == 1 && shuffleEnabled && smartShuffleEnabled) {
            plannedSmartNext?.takeIf { it in tracks.indices }?.let { return it }
            return SmartShuffle.pickNext(tracks, folderState.currentIndex, history.trackIds.toList(), history.artists.toList(), rng).also {
                plannedSmartNext = it
            }
        }
        val seq = order
        val cur = folderState.currentIndex
        return if (seq.isEmpty()) Math.floorMod(cur + step, tracks.size) else seq[Math.floorMod(seq.indexOf(cur) + step, seq.size)]
    }

    fun advanceNext(): LocalAudioTrack? = move(1)

    fun advancePrevious(): LocalAudioTrack? = move(-1)

    @Synchronized private fun move(step: Int): LocalAudioTrack? {
        if (tracks.isEmpty()) return null
        if (step > 0) {
            while (playNextFlow.value.isNotEmpty()) {
                val head = playNextFlow.value.first()
                playNextFlow.value = playNextFlow.value.drop(1)
                val qi = tracks.indexOfFirst { it.uri == head }
                if (qi >= 0) return switchIndex(qi)
            }
        }
        val nextIdx = if (repeating && step > 0) folderState.currentIndex else resolveNextIndex(step)
        return switchIndex(nextIdx)
    }

    private fun switchIndex(idx: Int): LocalAudioTrack {
        plannedSmartNext = null
        folderState = folderState.copy(currentIndex = idx)
        position = null
        trackStartedAtMs = clock.epochMillis()
        persistState()
        history.record(tracks[idx])
        return tracks[idx]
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
            catalogFlow.value = emptyList()
            return null
        }
        if (tracks.isEmpty()) refreshCatalog()
        val item = tracks.getOrNull(folderState.currentIndex) ?: return null
        val elapsed = (clock.epochMillis() - trackStartedAtMs).coerceIn(0L, item.durationMs.coerceAtLeast(1L))
        return TrackInfo(
            item.uri,
            item.title,
            item.artist,
            durationMs = item.durationMs,
            progressMs = position ?: elapsed,
            isPlaying = playing,
            shuffle = shuffleEnabled,
            repeatMode = if (repeatOne) "track" else "context",
            contextUri = folderState.treeUri,
        )
    }

    override suspend fun nextInQueue(): TrackInfo? =
        synchronized(this) {
            val queued = playNextFlow.value.firstNotNullOfOrNull { uri -> tracks.firstOrNull { it.uri == uri } }
            if (queued != null) {
                return TrackInfo(queued.uri, queued.title, queued.artist, durationMs = queued.durationMs, contextUri = folderState.treeUri)
            }
            if (tracks.isEmpty() || (tracks.size == 1 && !repeatOne)) return null
            val next = tracks.getOrNull(if (repeatOne) folderState.currentIndex else resolveNextIndex(1)) ?: return null
            TrackInfo(next.uri, next.title, next.artist, durationMs = next.durationMs, contextUri = folderState.treeUri)
        }

    fun catalog(): List<LocalAudioTrack> = tracks.toList()

    fun treeUri(): String = folderState.treeUri

    override suspend fun playContext(uri: String?): Boolean {
        if (!uri.isNullOrBlank() && uri != folderState.treeUri) selectFolder(uri, folderState.allowsAiMetadata)
        playing = true
        return tracks.isNotEmpty()
    }

    private fun loadState(): LocalFolderState =
        runCatching {
            val raw = store.getString(KEY) ?: return LocalFolderState()
            json.decodeFromString(LocalFolderState.serializer(), raw)
        }.getOrDefault(LocalFolderState())

    private fun persistState() = store.putString(KEY, json.encodeToString(LocalFolderState.serializer(), folderState))

    companion object {
        const val KEY = "local_folder_music_state_v1"
        private val SUPPORTED_MIMES = setOf("audio/mpeg", "audio/flac", "audio/ogg", "audio/wav", "audio/x-wav", "audio/mp4")

        fun isSupportedAudio(mimeType: String): Boolean = mimeType.lowercase() in SUPPORTED_MIMES
    }
}
