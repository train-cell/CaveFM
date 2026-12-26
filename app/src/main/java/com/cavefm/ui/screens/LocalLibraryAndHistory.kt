package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.ListeningHistoryEntity
import com.cavefm.music.LocalAudioTrack
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** NEW-07 & NEW-08: Local SAF audio library, search, Play-Next queue reorder/remove & Smart Shuffle. */
@Composable
internal fun LocalLibraryCard(
    localTracks: List<LocalAudioTrack>,
    playNextQueue: List<String>,
    smartShuffle: Boolean,
    folderSelected: Boolean = localTracks.isNotEmpty(),
    permissionRevoked: Boolean = false,
    scanning: Boolean = false,
    onPickFolder: (() -> Unit)? = null,
    onToggleSmartShuffle: () -> Unit,
    onPlayNext: (String, Boolean) -> Unit,
    onMoveQueued: (String, Int) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onClearQueue: () -> Unit,
) {
    var localQuery by rememberSaveable { mutableStateOf("") }
    val byUri = remember(localTracks) { localTracks.associateBy { it.uri } }
    val filtered =
        remember(localTracks, localQuery) {
            if (localQuery.isBlank()) {
                localTracks
            } else {
                localTracks.filter { it.title.contains(localQuery, true) || it.artist.contains(localQuery, true) }
            }
        }
    CaveCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stationCopy("Τοπική βιβλιοθήκη · ${localTracks.size}", "Local library · ${localTracks.size}"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = TextMuted,
            )
            if (localTracks.isNotEmpty()) {
                CaveChip(
                    stationCopy("Έξυπνη σειρά: ", "Smart shuffle: ") + if (smartShuffle) "ON" else "OFF",
                    smartShuffle,
                    onToggleSmartShuffle,
                )
            }
        }
        if (scanning) {
            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (permissionRevoked) {
            Text(
                stationCopy(
                    "Χάθηκε η πρόσβαση στον φάκελο μουσικής. Επίλεξε ξανά φάκελο.",
                    "Folder access was revoked. Choose your folder again.",
                ),
                color = com.cavefm.ui.theme.BroadcastCrimson,
                fontSize = 12.sp,
            )
        }
        if (!folderSelected || localTracks.isEmpty()) {
            Text(
                if (!folderSelected) {
                    stationCopy(
                        "Επίλεξε φάκελο MP3/FLAC/OGG/WAV για τοπική βιβλιοθήκη και «Παίξε μετά» χωρίς Spotify.",
                        "Pick a local audio folder (MP3/FLAC/OGG/WAV) for offline browsing and Play Next without Spotify.",
                    )
                } else {
                    stationCopy("Ο φάκελος δεν περιέχει αναγνώσιμα αρχεία ήχου.", "No readable audio files in this folder.")
                },
                color = TextMuted,
                fontSize = 12.sp,
            )
            onPickFolder?.let { pick ->
                androidx.compose.material3.Button(onClick = pick, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        stationCopy(
                            if (permissionRevoked) "Επίλεξε ξανά φάκελο" else "Επιλογή τοπικού φακέλου",
                            if (permissionRevoked) "Choose folder again" else "Choose local folder",
                        ),
                    )
                }
            }
            if (playNextQueue.isEmpty()) return@CaveCard
        }
        if (playNextQueue.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stationCopy("Επόμενα στην ουρά (${playNextQueue.size})", "Play next queue (${playNextQueue.size})"),
                    Modifier.weight(1f),
                    color = GlacialCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onClearQueue) { Text(stationCopy("Καθαρισμός", "Clear")) }
            }
            playNextQueue.forEachIndexed { idx, uri ->
                val tr = byUri[uri]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${idx + 1}. ${tr?.title ?: uri.substringAfterLast('/')}",
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp,
                    )
                    TextButton(onClick = { onMoveQueued(uri, -1) }, enabled = idx > 0) { Text("↑") }
                    TextButton(onClick = { onMoveQueued(uri, 1) }, enabled = idx < playNextQueue.lastIndex) { Text("↓") }
                    TextButton(onClick = { onRemoveQueued(uri) }) { Text("×") }
                }
            }
        }
        OutlinedTextField(
            value = localQuery,
            onValueChange = { localQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stationCopy("Αναζήτηση σε τοπικά κομμάτια", "Search local tracks")) },
        )
        filtered.take(50).forEach { t ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(t.artist, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { onPlayNext(t.uri, false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stationCopy("Παίξε μετά", "Play next"))
                }
            }
        }
        if (filtered.isEmpty()) {
            Text(stationCopy("Δεν βρέθηκαν κομμάτια", "No local matches"), color = TextMuted, fontSize = 12.sp)
        }
    }
}

/** NEW-10: Opt-in local listening history with retention selector, search, stars, delete & replay. */
@Composable
internal fun ListeningHistoryCard(
    history: List<ListeningHistoryEntity>,
    historyEnabled: Boolean,
    retentionDays: Int,
    timezone: String,
    localTrackUris: Set<String>,
    onHistoryToggle: () -> Unit,
    onRetentionChange: (Int) -> Unit,
    onHistoryStar: (Long, Boolean) -> Unit,
    onHistoryDelete: (Long) -> Unit,
    onHistoryClear: () -> Unit,
    onReplayLocal: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFavs by rememberSaveable { mutableStateOf(false) }
    val fmt = remember(timezone) { DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.of(timezone)) }
    val shown =
        remember(history, query, onlyFavs) {
            history.filter { h ->
                (!onlyFavs || h.favorite) &&
                    (query.isBlank() || h.title.contains(query, true) || h.artist.contains(query, true))
            }
        }
    CaveCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stationCopy("Ιστορικό ακρόασης", "Listening history"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = TextMuted,
            )
            CaveChip(if (historyEnabled) "ON" else "OFF", historyEnabled, onHistoryToggle)
        }
        if (!historyEnabled) {
            Text(
                stationCopy(
                    "Απενεργοποιημένο από προεπιλογή · αποθηκεύεται μόνο τοπικά όταν το ενεργοποιήσεις.",
                    "Off by default · stored locally only when enabled.",
                ),
                color = TextMuted,
                fontSize = 12.sp,
            )
            return@CaveCard
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 7, 30).forEach { days ->
                CaveChip("${days}d", retentionDays == days) { onRetentionChange(days) }
            }
            CaveChip(stationCopy("Αγαπημένα ★", "Favorites ★"), onlyFavs) { onlyFavs = !onlyFavs }
        }
        Text(
            stationCopy(
                "Διατήρηση $retentionDays ημ. — η λήξη και η διαγραφή καθαρίζουν και τα αγαπημένα (★). Δεν στέλνεται σε AI.",
                "Kept for $retentionDays d — expiry and delete also remove starred favorites (★). Never sent to AI.",
            ),
            color = TextMuted,
            fontSize = 11.sp,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stationCopy("Φίλτρο ιστορικού", "Filter history")) },
        )
        shown.take(40).forEach { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (h.favorite) "★ " else "") + h.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "${h.artist} · ${fmt.format(Instant.ofEpochMilli(h.playedAtEpochMs))}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (h.trackId in localTrackUris) {
                    TextButton(onClick = { onReplayLocal(h.trackId) }) { Text("▶") }
                }
                TextButton(onClick = { onHistoryStar(h.id, !h.favorite) }) { Text(if (h.favorite) "★" else "☆") }
                TextButton(onClick = { onHistoryDelete(h.id) }) { Text("×") }
            }
        }
        if (shown.isEmpty()) {
            Text(stationCopy("Δεν υπάρχουν εγγραφές ακόμη", "No entries yet"), color = TextMuted, fontSize = 12.sp)
        }
        if (history.isNotEmpty()) {
            TextButton(onClick = onHistoryClear) { Text(stationCopy("Διαγραφή όλων", "Clear all")) }
        }
    }
}
