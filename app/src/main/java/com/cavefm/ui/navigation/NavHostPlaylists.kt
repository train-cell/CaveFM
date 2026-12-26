package com.cavefm.ui.navigation

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cavefm.data.db.ListeningHistoryEntity
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSourceType
import com.cavefm.ui.screens.PlaylistsScreen
import com.cavefm.ui.viewmodel.PlaylistsViewModel
import com.cavefm.ui.viewmodel.StationUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PlaylistsPanel(
    container: AppContainer,
    stationState: StationUiState,
    spotifyConnected: Boolean,
    spotifyAuthGen: Long,
    personas: List<DjPersona>,
    historyEntries: List<ListeningHistoryEntity>,
    onConnectSpotify: () -> Unit,
    onPlayPlaylist: (SpotifyPlaylist) -> Unit,
    onPlayTracks: (List<TrackInfo>) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsRepo.settings.collectAsStateWithLifecycle()
    val localTracks by container.radio.localFolderSource.catalogState
        .collectAsStateWithLifecycle()
    val playNextQueue by container.radio.localFolderSource.playNextState
        .collectAsStateWithLifecycle()
    var smartShuffle by remember { mutableStateOf(container.radio.localFolderSource.isSmartShuffleEnabled()) }
    var scanningLocal by remember { mutableStateOf(false) }
    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                scope.launch {
                    scanningLocal = true
                    try {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            container.radio.localFolderSource.selectFolder(uri.toString(), settings.allowSourceMetadataToAi)
                        }
                        container.settingsRepo.update { it.copy(musicSource = MusicSourceType.LOCAL_FOLDER.name) }
                        container.radio.selectMusicSource(MusicSourceType.LOCAL_FOLDER)
                    } finally {
                        scanningLocal = false
                    }
                }
            }
        }
    val playlistsVm: PlaylistsViewModel =
        viewModel(factory = viewModelFactory { initializer { PlaylistsViewModel(container) } })
    PlaylistsScreen(
        vm = playlistsVm,
        currentTrack = stationState.currentTrack,
        spotifyConnected = spotifyConnected,
        authGeneration = spotifyAuthGen,
        personas = personas,
        onConnectSpotify = onConnectSpotify,
        onPlayPlaylist = onPlayPlaylist,
        onPlayTracks = onPlayTracks,
        onAssign = onAssign,
        localTracks = localTracks,
        playNextQueue = playNextQueue,
        smartShuffle = smartShuffle,
        localFolderSelected =
            container.radio.localFolderSource
                .treeUri()
                .isNotBlank(),
        localPermissionRevoked = container.radio.localFolderSource.permissionRevoked,
        localScanning = scanningLocal,
        onPickLocalFolder = { folderPicker.launch(null) },
        onToggleSmartShuffle = {
            smartShuffle = !smartShuffle
            container.radio.localFolderSource.setSmartShuffle(smartShuffle)
            container.director.queueChanged()
        },
        // NEW-07: Every local queue change cancels stale predictions immediately via queueChanged().
        onPlayNext = { uri, front ->
            container.radio.localFolderSource.queueNext(uri, front = front)
            container.director.queueChanged()
        },
        onMoveQueued = { uri, delta ->
            container.radio.localFolderSource.moveQueued(uri, delta)
            container.director.queueChanged()
        },
        onRemoveQueued = { uri ->
            container.radio.localFolderSource.removeFromQueue(uri)
            container.director.queueChanged()
        },
        onClearQueue = {
            container.radio.localFolderSource.clearPlayNext()
            container.director.queueChanged()
        },
        history = historyEntries,
        historyEnabled = settings.listeningHistoryEnabled,
        retentionDays = settings.historyRetentionDays,
        timezone = settings.timezone,
        offlineStrict = settings.offlineStrict,
        onHistoryToggle = { container.settingsRepo.update { it.copy(listeningHistoryEnabled = !it.listeningHistoryEnabled) } },
        onRetentionChange = { days ->
            container.settingsRepo.update { it.copy(historyRetentionDays = days) }
            container.appScope.launch(Dispatchers.IO) {
                val cutoff = container.clock.epochMillis() - days.coerceIn(1, 30) * 86_400_000L
                runCatching { container.db.listeningHistoryDao().pruneOlderThan(cutoff) }
            }
        },
        onHistoryStar = { id, fav -> container.appScope.launch { container.db.listeningHistoryDao().setFavorite(id, fav) } },
        onHistoryDelete = { id -> container.appScope.launch { container.db.listeningHistoryDao().delete(id) } },
        onHistoryClear = { container.appScope.launch { container.db.listeningHistoryDao().clear() } },
    )
}
