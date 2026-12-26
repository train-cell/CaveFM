package com.cavefm.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cavefm.core.TimeProvider
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.SpotifyLibrary
import com.cavefm.radio.ShoutoutSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DedicationResult { REJECTED, STORAGE_ERROR, CONFIRMED }

internal class Dedication<T>(
    private val queue: suspend (T) -> Boolean,
    private val insert: suspend (T) -> Unit,
) {
    private val lock = Mutex()
    private val queued = mutableSetOf<T>()

    suspend fun send(track: T): DedicationResult =
        lock.withLock {
            try {
                if (track !in queued) {
                    if (!queue(track))return@withLock DedicationResult.REJECTED
                    queued += track
                }
                insert(track)
                queued -= track
                DedicationResult.CONFIRMED
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (_: Exception) {
                if (track in queued)DedicationResult.STORAGE_ERROR else DedicationResult.REJECTED
            }
        }
}

data class LibraryState(
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val liked: List<TrackInfo> = emptyList(),
    val query: String = "",
    val results: List<TrackInfo> = emptyList(),
    val message: String? = null,
    val loading: Boolean = false,
    val searching: Boolean = false,
    val sending: Boolean = false,
    val error: Boolean = false,
    val searched: Boolean = false,
)

class PlaylistsViewModel(
    private val api: SpotifyLibrary,
    private val shoutouts: ShoutoutSource,
    private val clock: TimeProvider,
    // FIX-02: automatic dedication text must respect the metadata-sharing choice.
    private val allowMetadata: () -> Boolean = { true },
) : ViewModel() {
    /** Production wiring: the three seams come from the manual DI graph. */
    constructor(graph: AppContainer) : this(
        graph.spotifyApi,
        graph.shoutoutSource,
        graph.clock,
        allowMetadata = { graph.settingsRepo.settings.value.allowSourceMetadataToAi },
    )

    private val current = MutableStateFlow(LibraryState())
    val state = current.asStateFlow()
    private var search: Job? = null
    private var refresh: Job? = null
    private var auth: Long? = null
    private val dedication =
        Dedication<TrackInfo>(
            { api.queue("spotify:track:" + it.id) },
            { track ->
                shoutouts.insert(
                    ShoutoutItem(
                        sender = "Listener Dedication",
                        message = if (allowMetadata()) "Next up by request: " + track.displayName else "",
                        requestedTrackUri = "spotify:track:" + track.id,
                        createdAtEpochMs = clock.epochMillis(),
                        isAutoDedication = true,
                    ),
                )
            },
        )

    fun connection(
        connected: Boolean,
        generation: Long,
    ) {
        if (!connected) {
            search?.cancel()
            refresh?.cancel()
            auth = null
            current.value = LibraryState()
        } else if (auth != generation) {
            auth = generation
            reload()
        }
    }

    fun reload() {
        refresh?.cancel()
        refresh =
            viewModelScope.launch {
                current.update { it.copy(loading = true, message = null) }
                try {
                    val playlists = api.playlists()
                    val failed = api.lastError != null
                    val liked = api.likedTracks()
                    val err = failed || api.lastError != null
                    current.update {
                        it.copy(
                            playlists = playlists,
                            liked = liked,
                            error = err,
                            message = if (err)"Could not load the full library. Refresh or reconnect." else null,
                        )
                    }
                } catch (
                    e: CancellationException,
                ) {
                    throw e
                } catch (
                    _: Exception,
                ) {
                    current.update { it.copy(message = "Library unavailable. Retry.", error = true) }
                } finally {
                    current.update { it.copy(loading = false) }
                }
            }
    }

    fun edit(query: String) {
        search?.cancel()
        current.update { it.copy(query = query, results = emptyList(), searching = false, searched = false, error = false, message = null) }
    }

    fun find() {
        val query = current.value.query.trim()
        if (query.isBlank())return
        search?.cancel()
        search =
            viewModelScope.launch {
                current.update { it.copy(searching = true, error = false, message = null) }
                try {
                    val matches = api.searchChecked(query)
                    current.update { it.copy(results = matches, searched = true) }
                } catch (
                    e: CancellationException,
                ) {
                    throw e
                } catch (
                    _: Exception,
                ) {
                    current.update { it.copy(error = true, message = "Search failed. Retry.") }
                } finally {
                    current.update { it.copy(searching = false) }
                }
            }
    }

    fun dedicate(track: TrackInfo) {
        if (current.value.sending)return
        current.update { it.copy(sending = true, message = null) }
        viewModelScope.launch {
            val result = dedication.send(track)
            current.update {
                when (result) {
                    DedicationResult.REJECTED -> it.copy(sending = false, error = true, message = "Queue rejected. Retry.")
                    DedicationResult.STORAGE_ERROR ->
                        it.copy(
                            sending = false,
                            error = true,
                            message = "Track queued. Tap again to save just the dedication.",
                        )
                    DedicationResult.CONFIRMED ->
                        it.copy(
                            sending = false,
                            error = false,
                            query = "",
                            results = emptyList(),
                            searched = false,
                            message =
                                "Queued · " + track.displayName,
                        )
                }
            }
        }
    }
}
