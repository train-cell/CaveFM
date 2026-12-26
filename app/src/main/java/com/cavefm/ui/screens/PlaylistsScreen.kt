package com.cavefm.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.data.db.ListeningHistoryEntity
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.LocalAudioTrack
import com.cavefm.ui.components.AlbumWindow
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.PlaylistsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    vm: PlaylistsViewModel,
    currentTrack: TrackInfo?,
    spotifyConnected: Boolean,
    authGeneration: Long,
    personas: List<DjPersona>,
    onConnectSpotify: () -> Unit,
    onPlayPlaylist: (SpotifyPlaylist) -> Unit,
    onPlayTracks: (List<TrackInfo>) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
    localTracks: List<LocalAudioTrack> = emptyList(),
    playNextQueue: List<String> = emptyList(),
    smartShuffle: Boolean = true,
    localFolderSelected: Boolean = localTracks.isNotEmpty(),
    localPermissionRevoked: Boolean = false,
    localScanning: Boolean = false,
    onPickLocalFolder: (() -> Unit)? = null,
    onToggleSmartShuffle: () -> Unit = {},
    onPlayNext: (String, Boolean) -> Unit = { _, _ -> },
    onMoveQueued: (String, Int) -> Unit = { _, _ -> },
    onRemoveQueued: (String) -> Unit = {},
    onClearQueue: () -> Unit = {},
    history: List<ListeningHistoryEntity> = emptyList(),
    historyEnabled: Boolean = false,
    retentionDays: Int = 7,
    timezone: String = "Europe/Athens",
    offlineStrict: Boolean = false,
    onHistoryToggle: () -> Unit = {},
    onRetentionChange: (Int) -> Unit = {},
    onHistoryStar: (Long, Boolean) -> Unit = { _, _ -> },
    onHistoryDelete: (Long) -> Unit = {},
    onHistoryClear: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var grid by rememberSaveable { mutableStateOf(false) }
    var liked by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<SpotifyPlaylist?>(null) }
    val localUris = remember(localTracks) { localTracks.map { it.uri }.toSet() }
    LaunchedEffect(spotifyConnected, authGeneration) { vm.connection(spotifyConnected, authGeneration) }

    selected?.let { playlist ->
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text(playlist.name, style = MaterialTheme.typography.headlineSmall)
                Text(playlist.owner + " · " + playlist.trackCount + " tracks", color = TextMuted)
                personas.forEach { dj ->
                    CaveChip(dj.name + "  /  " + dj.startHour + "–" + dj.endHour, dj.assignedPlaylistUri == playlist.uri) {
                        onAssign(dj, playlist)
                        selected = null
                    }
                }
            }
        }
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .stationSurface()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ScreenHeading(
                        stationCopy("Λίστες & Μουσική", "Playlists"),
                        stationCopy("Τοπικά  /  Ιστορικό  /  Spotify", "Spotify  /  Local  /  History"),
                    )
                }
                if (spotifyConnected) IconButton(onClick = vm::reload) { Icon(Icons.Default.Refresh, "Refresh") }
            }
        }
        // NEW-07 & NEW-08: Local SAF library is ALWAYS shown (including empty/pick-folder state) even without Spotify!
        item {
            LocalLibraryCard(
                localTracks = localTracks,
                playNextQueue = playNextQueue,
                smartShuffle = smartShuffle,
                folderSelected = localFolderSelected,
                permissionRevoked = localPermissionRevoked,
                scanning = localScanning,
                onPickFolder = onPickLocalFolder,
                onToggleSmartShuffle = onToggleSmartShuffle,
                onPlayNext = onPlayNext,
                onMoveQueued = onMoveQueued,
                onRemoveQueued = onRemoveQueued,
                onClearQueue = onClearQueue,
            )
        }
        // NEW-10: Opt-in local history is ALWAYS accessible regardless of Spotify!
        item {
            ListeningHistoryCard(
                history = history,
                historyEnabled = historyEnabled,
                retentionDays = retentionDays,
                timezone = timezone,
                localTrackUris = localUris,
                onHistoryToggle = onHistoryToggle,
                onRetentionChange = onRetentionChange,
                onHistoryStar = onHistoryStar,
                onHistoryDelete = onHistoryDelete,
                onHistoryClear = onHistoryClear,
                onReplayLocal = { uri -> onPlayNext(uri, true) },
            )
        }
        if (!spotifyConnected) {
            item {
                CaveCard {
                    Text(
                        stationCopy(
                            "Σύνδεσε Spotify Premium (PKCE) · Βάλε πρώτα το Client ID στο Σύστημα → Vault.",
                            "Connect Spotify Premium (PKCE) · Set your Client ID in System → Vault first.",
                        ),
                    )
                    Button(onClick = onConnectSpotify) { Text(stationCopy("Σύνδεση Spotify", "Connect Spotify")) }
                }
            }
        } else {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaveChip("Playlists · " + state.playlists.size, !liked) { liked = false }
                    CaveChip("♥ Liked Songs · " + state.liked.size, liked) { liked = true }
                    if (!liked) CaveChip(if (grid) "List" else "Grid", grid) { grid = !grid }
                }
                OutlinedTextField(
                    state.query,
                    vm::edit,
                    Modifier.fillMaxWidth(),
                    enabled = !state.sending,
                    singleLine = true,
                    label = { Text("Search & dedicate a track") },
                    trailingIcon = {
                        Row {
                            if (state.query.isNotBlank()) TextButton(onClick = { vm.edit("") }) { Text("Clear") }
                            TextButton(onClick = vm::find, enabled = !state.searching) { Text(if (state.error) "Retry" else "Go") }
                        }
                    },
                )
                if (state.loading || state.searching || state.sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.searched && state.results.isEmpty()) Text("No matches", color = TextMuted)
                state.message?.let { Text(it, color = if (state.error) BroadcastCrimson else MonitoringEmerald) }
            }
            items(state.results) { track ->
                Text(
                    "+ Queue & dedicate · " + track.displayName,
                    Modifier.fillMaxWidth().clickable(enabled = !state.sending) { vm.dedicate(track) }.padding(vertical = 16.dp),
                    color = GlacialCyan,
                )
            }
            if (liked && state.liked.isNotEmpty()) {
                val matches = state.liked.filter { it.displayName.contains(filter, ignoreCase = true) }
                item {
                    OutlinedTextField(
                        filter,
                        { filter = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("Filter Liked Songs") },
                        singleLine = true,
                    )
                    Button(
                        onClick = { onPlayTracks(matches) },
                        enabled = matches.isNotEmpty(),
                    ) { Text("♥ Play Liked Songs (${matches.size})") }
                }
                items(matches) { track ->
                    if (track.id == currentTrack?.id && currentTrack.isPlaying) Text("● NOW PLAYING", color = MonitoringEmerald)
                    LikedTrackRow(track, { onPlayTracks(matches.drop(matches.indexOf(track))) }, { vm.dedicate(track) })
                }
            } else if (!liked && state.playlists.isNotEmpty()) {
                items(state.playlists.chunked(if (grid) 2 else 1)) { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { p ->
                            Column(Modifier.weight(1f)) {
                                if (p.uri == currentTrack?.contextUri &&
                                    currentTrack.isPlaying
                                ) {
                                    Text("● NOW PLAYING", color = MonitoringEmerald)
                                }
                                if (!grid) {
                                    PlaylistCard(p, personas, onPlayPlaylist, onAssign)
                                } else {
                                    AlbumWindow(
                                        p.imageUrl,
                                        Modifier.fillMaxWidth().aspectRatio(1f).clickable { onPlayPlaylist(p) },
                                        offlineStrict = offlineStrict,
                                    )
                                    Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                                    val assigned = personas.filter { it.assignedPlaylistUri == p.uri }.joinToString { it.name }
                                    if (assigned.isNotEmpty()) Text(assigned, color = MonitoringEmerald)
                                    TextButton(onClick = { onPlayPlaylist(p) }) { Text("▶ Play · " + p.trackCount) }
                                }
                                TextButton(onClick = { selected = p }) { Text("Assign to shift") }
                            }
                        }
                        if (grid && pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else if (!state.loading) {
                item {
                    CaveCard {
                        Text(if (liked) "No Liked Songs. Reconnect to grant access." else "No playlists. Reconnect to refresh scopes.")
                        Button(onClick = onConnectSpotify) { Text("Reconnect Spotify") }
                    }
                }
            }
        }
    }
}
