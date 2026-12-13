package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted

@Composable
internal fun TabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) GlacialCyan else TextMuted,
        modifier =
            Modifier
                .clip(CircleShape)
                .background(if (selected) CavernCobalt.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surface)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
internal fun LikedTrackRow(
    track: TrackInfo,
    onPlay: () -> Unit,
    onDedicate: () -> Unit,
) {
    CaveCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MusicNote, null, tint = TextMuted, modifier = Modifier.size(22.dp))
                if (!track.albumArtUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = track.albumArtUrl,
                        contentDescription = track.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(track.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, fontSize = 12.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CavernCobalt)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.PlayArrow, "Play track") }
            Text(
                "+Ded",
                fontSize = 11.sp,
                color = GlacialCyan,
                modifier = Modifier.clickable(onClick = onDedicate).padding(horizontal = 8.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
internal fun PlaylistCard(
    playlist: SpotifyPlaylist,
    personas: List<DjPersona>,
    onPlay: (SpotifyPlaylist) -> Unit,
    onAssign: (DjPersona, SpotifyPlaylist) -> Unit,
) {
    CaveCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.LibraryMusic, null, tint = TextMuted, modifier = Modifier.size(26.dp))
                if (!playlist.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = playlist.imageUrl,
                        contentDescription = playlist.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(playlist.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${playlist.owner.ifBlank { "Spotify" }} • ${playlist.trackCount} tracks", fontSize = 12.sp, color = TextMuted)
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CavernCobalt)
                    .clickable { onPlay(playlist) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.PlayArrow, "Play playlist") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            .padding(horizontal = 10.dp, vertical = 16.dp),
                )
            }
        }
    }
}
