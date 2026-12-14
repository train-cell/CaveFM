package com.cavefm.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.SpotifyApiClient
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.launch

/** Native Spotify playlist & Liked Songs picker with direct playback, shift assignment & dedications. */
@Composable
fun PlaylistsScreen(
    spotify: SpotifyApiClient,
    spotifyConnected: Boolean,
    authGeneration: Long = 0L,
    personas: List<DjPersona>,
    onConnectSpotify: () -> Unit,
    onPlayPlaylist: (SpotifyPlaylist) -> Unit,
    onPlayTracks: (List<TrackInfo>) -> Unit,
    onDedicateTrack: (TrackInfo) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
) {
    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>>(emptyList()) }
    var liked by remember { mutableStateOf<List<TrackInfo>>(emptyList()) }
    var showLiked by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<TrackInfo>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reloadAll() {
        loading = true
        playlists = runCatching { spotify.playlists() }.getOrDefault(emptyList())
        val plErr = spotify.lastError
        liked = runCatching { spotify.likedTracks() }.getOrDefault(emptyList())
        val likedErr = spotify.lastError
        loading = false
        statusMessage =
            when {
                plErr != null -> plErr
                showLiked && likedErr != null -> "$likedErr (tap Reconnect Spotify to grant Liked Songs)"
                else -> "Loaded ${playlists.size} playlists • ${liked.size} liked songs"
            }
    }

    LaunchedEffect(spotifyConnected, authGeneration) {
        if (spotifyConnected) reloadAll()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                ScreenHeading("Playlists", "Your Spotify playlists, Liked Songs & shifts")
            }
            if (spotifyConnected) {
                IconButton(onClick = { scope.launch { reloadAll() } }) { Icon(Icons.Default.Refresh, "Refresh") }
            }
        }

        if (!spotifyConnected) {
            StudioCard {
                Text("Connect Spotify Premium (PKCE)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Personal in-home playback only. Add your Spotify Client ID in System -> Credentials first.",
                    fontSize = 12.sp,
                    color = TextMuted,
                )
                Button(onClick = onConnectSpotify) { Text("Connect Spotify") }
            }
            return
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabChip("Playlists (${playlists.size})", !showLiked) { showLiked = false }
            TabChip("♥ Liked Songs (${liked.size})", showLiked) { showLiked = true }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            label = { Text("Search & dedicate a track") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = {
                Button(
                    onClick = {
                        if (query.isNotBlank()) {
                            scope.launch {
                                results = runCatching { spotify.search(query) }.getOrDefault(emptyList())
                            }
                        }
                    },
                ) { Text("Go") }
            },
        )
        results.forEach { track ->
            Text(
                "+ Queue & Dedicate: ${track.displayName}",
                fontSize = 13.sp,
                color = GlacialCyan,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDedicateTrack(track)
                            statusMessage = "Queued dedication: ${track.displayName}"
                            results = emptyList()
                            query = ""
                        }.padding(vertical = 4.dp),
            )
        }
        statusMessage?.let {
            Text(it, fontSize = 12.sp, color = if ("HTTP" in it || "error" in it) GlacialCyan else MonitoringEmerald)
        }
        if (loading) Text("Loading from Spotify…", fontSize = 12.sp, color = TextMuted)

        if (!showLiked) {
            if (playlists.isEmpty() && !loading) {
                StudioCard {
                    Text("No playlists returned yet.", fontWeight = FontWeight.SemiBold)
                    Text(
                        "If you just connected or updated permissions, tap Reconnect Spotify to refresh scopes.",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    Button(onClick = onConnectSpotify) { Text("Reconnect Spotify") }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        PlaylistCard(playlist, personas, onPlayPlaylist, onAssign)
                    }
                }
            }
        } else {
            if (liked.isEmpty() && !loading) {
                StudioCard {
                    Text("No Liked Songs loaded yet.", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Tap Reconnect Spotify once to grant the user-library-read permission for Liked Songs.",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    Button(onClick = onConnectSpotify) { Text("Reconnect Spotify") }
                }
            } else {
                Button(onClick = { onPlayTracks(liked) }, modifier = Modifier.fillMaxWidth()) {
                    Text("♥ Play Liked Songs (${liked.size})")
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(liked, key = { it.id }) { track ->
                        LikedTrackRow(
                            track = track,
                            onPlay = {
                                val start = liked.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                onPlayTracks(liked.drop(start))
                            },
                            onDedicate = {
                                onDedicateTrack(track)
                                statusMessage = "Queued dedication: ${track.displayName}"
                            },
                        )
                    }
                }
            }
        }
    }
}
