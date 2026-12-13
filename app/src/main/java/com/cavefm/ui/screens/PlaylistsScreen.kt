package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.SpotifyApiClient
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.launch

/** Native Spotify playlist picker with direct playback, shift assignment & track dedications. */
@Composable
fun PlaylistsScreen(
    spotify: SpotifyApiClient,
    spotifyConnected: Boolean,
    personas: List<DjPersona>,
    onConnectSpotify: () -> Unit,
    onPlayPlaylist: (SpotifyPlaylist) -> Unit,
    onDedicateTrack: (TrackInfo) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
) {
    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<TrackInfo>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(spotifyConnected) {
        if (spotifyConnected) {
            playlists = runCatching { spotify.playlists() }.getOrDefault(emptyList())
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                ScreenHeading("Playlists", "Play now or bind a playlist per shift")
            }
            if (spotifyConnected) {
                IconButton(
                    onClick = {
                        scope.launch {
                            playlists = runCatching { spotify.playlists() }.getOrDefault(emptyList())
                            statusMessage = "Loaded ${playlists.size} playlists"
                        }
                    },
                ) { Icon(Icons.Default.Refresh, "Refresh playlists") }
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

        if (personas.isNotEmpty()) {
            StudioCard {
                Text("SHIFT AUTOMATION", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                personas.forEach { p ->
                    Text(
                        "${p.name} (${p.startHour}:00–${p.endHour}:00): ${p.assignedPlaylistName ?: "Unassigned"}",
                        fontSize = 12.sp,
                        color = if (p.assignedPlaylistUri != null) MonitoringEmerald else TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
        statusMessage?.let { Text(it, fontSize = 12.sp, color = MonitoringEmerald) }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(playlists, key = { it.id }) { playlist ->
                PlaylistCard(playlist, personas, onPlayPlaylist, onAssign)
            }
        }
    }
}

@Composable
private fun PlaylistCard(
    playlist: SpotifyPlaylist,
    personas: List<DjPersona>,
    onPlay: (SpotifyPlaylist) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
) {
    StudioCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = playlist.imageUrl,
                    contentDescription = playlist.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(playlist.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${playlist.owner.ifBlank { "Spotify" }} • ${playlist.trackCount} tracks", fontSize = 12.sp, color = TextMuted)
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(CavernCobalt)
                    .clickable { onPlay(playlist) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, "Play playlist")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            personas.forEach { persona ->
                val assigned = persona.assignedPlaylistUri == playlist.uri
                Text(
                    if (assigned) "✓ ${persona.name}" else persona.name,
                    fontSize = 11.sp,
                    fontWeight = if (assigned) FontWeight.Bold else FontWeight.Normal,
                    color = if (assigned) GlacialCyan else TextMuted,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (assigned) CavernCobalt.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { onAssign(persona, playlist) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
