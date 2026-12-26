package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.HourRehearsalSimulator
import com.cavefm.radio.ListenerFeedbackStore
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

/** NEW-13: Listener reactions to the last real break; explicit proposals after 3 distinct breaks + Undo. */
@Composable
fun ListenerFeedbackCard(
    container: AppContainer,
    store: ListenerFeedbackStore,
) {
    val events by container.db
        .ledger()
        .events(0L)
        .collectAsStateWithLifecycle(emptyList())
    val settings by container.settingsRepo.settings.collectAsStateWithLifecycle()
    val revision by store.revision.collectAsStateWithLifecycle()
    val last = events.firstOrNull { it.automatic && it.status == "aired" } ?: events.firstOrNull { it.automatic }
    val proposal = remember(revision, settings.formatClock) { store.proposal(settings.formatClock) }
    val canUndo = remember(revision) { store.canUndo() }
    val votes = remember(revision) { store.votes() }

    CaveCard {
        Text(stationCopy("ΠΕΣ ΣΤΟΝ DJ", "TELL THE DJ"), style = MaterialTheme.typography.labelLarge, color = TextMuted)
        if (last == null) {
            Text(
                stationCopy("Καμία παρέμβαση ακόμη.", "No aired DJ breaks yet."),
                color = TextMuted,
                fontSize = 12.sp,
            )
        } else {
            val voted = votes[last.breakId]
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaveChip(stationCopy("Μου άρεσε", "Liked"), voted == "liked") { store.vote(last.breakId, "liked") }
                CaveChip(stationCopy("Πιο σύντομα", "Shorter"), voted == "shorter") { store.vote(last.breakId, "shorter") }
                CaveChip(stationCopy("Πιο αραιά", "Sparser"), voted == "sparser") { store.vote(last.breakId, "sparser") }
            }
            if (voted != null) {
                Text(
                    stationCopy("Καταγράφηκε αντίδραση για ${last.breakId}: $voted", "Recorded reaction for ${last.breakId}: $voted"),
                    color = TextMuted,
                    fontSize = 11.sp,
                )
            }
        }
        proposal?.let { p ->
            Text(
                stationCopy(
                    "Πρόταση: ${p.field} ${p.oldValue} → ${p.newValue}",
                    "Suggestion: ${p.field} ${p.oldValue} → ${p.newValue}",
                ),
                color = GlacialCyan,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaveChip(stationCopy("Εφαρμογή", "Apply"), false) {
                    container.settingsRepo.update { cur -> store.applyProposal(p, cur) }
                }
                CaveChip(stationCopy("Απόρριψη", "Dismiss"), false) { store.dismissDirection(p.direction) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canUndo) {
                TextButton(onClick = {
                    container.settingsRepo.update { cur -> store.undoLastApplied(cur) }
                }) { Text(stationCopy("Αναίρεση αλλαγής", "Undo change")) }
            }
            if (votes.isNotEmpty() || canUndo) {
                TextButton(onClick = { store.clear() }) { Text(stationCopy("Καθαρισμός", "Clear reactions")) }
            }
        }
    }
}

/** NEW-16: Real local offline rehearsal & strict offline mode readiness — zero network calls & off-main IO. */
@Composable
fun OfflineRehearsalCard(
    container: AppContainer,
    settings: StationSettings,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
) {
    val greek =
        androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            .language == "el"
    val folder = container.radio.localFolderSource.treeUri()
    val localTracks by container.radio.localFolderSource.catalogState
        .collectAsStateWithLifecycle()
    val personas by container.personaRepo.observePersonas().collectAsStateWithLifecycle(emptyList())
    var clips by remember { mutableStateOf(com.cavefm.radio.AssetCounts(0, 0, 0, 0)) }
    var unhealthy by remember { mutableStateOf(0) }
    var clipsByDj by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    androidx.compose.runtime.LaunchedEffect(settings.offlineStrict, folder) {
        val loaded =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val c = container.assetFactory.counts()
                val scripts = container.assetFactory.scripts()
                val checks = scripts.map { it to container.assetFactory.inspectAsset(it) }
                val bad = checks.count { it.second.health != com.cavefm.radio.AssetHealth.VALID }
                val byDj =
                    checks
                        .filter { it.second.health == com.cavefm.radio.AssetHealth.VALID }
                        .groupingBy { it.first.personaName.orEmpty() }
                        .eachCount()
                Triple(c, bad, byDj)
            }
        clips = loaded.first
        unhealthy = loaded.second
        clipsByDj = loaded.third
    }
    var rehearsalSummary by remember { mutableStateOf<String?>(null) }
    val revoked = container.radio.localFolderSource.permissionRevoked
    val affectedHours =
        remember(personas, clipsByDj, revoked, localTracks.size) {
            when {
                revoked || localTracks.isEmpty() -> listOf("00:00–24:00 (SAF folder)")
                else ->
                    personas
                        .filter { it.enabled && (clipsByDj[it.name] ?: 0) == 0 }
                        .map { "${it.name} (%02d:00–%02d:00)".format(it.startHour, it.endHour) }
            }
        }

    CaveCard {
        Text(
            stationCopy("ΠΡΟΒΑ & ΛΕΙΤΟΥΡΓΙΑ ΧΩΡΙΣ ΔΙΚΤΥΟ", "OFFLINE REHEARSAL & STRICT MODE"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        KeyValue(
            stationCopy("Τοπικός φάκελος SAF", "Local SAF folder"),
            if (folder.isBlank()) {
                stationCopy("δεν έχει επιλεγεί", "not selected")
            } else if (revoked) {
                stationCopy("ανακλήθηκε άδεια", "permission revoked")
            } else {
                "${localTracks.size} tracks"
            },
            if (folder.isBlank() || revoked) ArmedAmber else MonitoringEmerald,
        )
        KeyValue(
            stationCopy("Τοπικά clips", "Local clips"),
            "${clips.fallbacks} fallback · ${clips.stingers} stingers · ${clips.skits} skits",
            if (clips.fallbacks > 0) MonitoringEmerald else ArmedAmber,
        )
        if (personas.isNotEmpty()) {
            val djLine = personas.filter { it.enabled }.joinToString(" · ") { "${it.name}:${clipsByDj[it.name] ?: 0}" }
            KeyValue(stationCopy("Clips ανά DJ", "Clips per DJ"), djLine)
        }
        KeyValue(
            stationCopy("Ανθυγιεινά manifest", "Unhealthy manifest"),
            "$unhealthy",
            if (unhealthy == 0) MonitoringEmerald else BroadcastCrimson,
        )
        if (affectedHours.isNotEmpty()) {
            Text(
                stationCopy(
                    "Ώρες που επηρεάζονται: ${affectedHours.joinToString()} — διόρθωση από Στούντιο (Asset Factory) ή επανεπιλογή φακέλου.",
                    "Affected hours: ${affectedHours.joinToString()} — fix via Studio Asset Factory or re-select folder.",
                ),
                color = ArmedAmber,
                fontSize = 11.sp,
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CaveChip(
                stationCopy("Αυστηρή offline: ", "Strict offline: ") + if (settings.offlineStrict) "ON" else "OFF",
                settings.offlineStrict,
            ) { onUpdateSettings { it.copy(offlineStrict = !it.offlineStrict) } }
            Button(onClick = {
                val slots =
                    HourRehearsalSimulator.simulateHour(
                        startHour =
                            java.time.LocalTime
                                .now()
                                .hour,
                        trackDurationsSec = List(12) { 210 },
                        personas = personas,
                        config = settings.formatClock,
                        seed = 1088L,
                        columnConfigs = settings.columnConfigs,
                    )
                val ready = localTracks.isNotEmpty() && clips.fallbacks > 0 && unhealthy == 0 && !revoked
                rehearsalSummary =
                    if (ready) {
                        if (greek) {
                            "OK · ${slots.size} παρεμβάσεις σε πρόβα με 0 κλήσεις δικτύου · ${localTracks.size} τοπικά κομμάτια έτοιμα."
                        } else {
                            "OK · ${slots.size} breaks simulated with 0 network calls · ${localTracks.size} local tracks ready."
                        }
                    } else {
                        if (greek) {
                            "Χρειάζεται προετοιμασία · ${slots.size} παρεμβάσεις (0 κλήσεις): φάκελος=${localTracks.size}, fallbacks=${clips.fallbacks}, σφάλματα=$unhealthy."
                        } else {
                            "Needs prep · ${slots.size} breaks simulated (0 calls): folder=${localTracks.size}, fallbacks=${clips.fallbacks}, unhealthy=$unhealthy."
                        }
                    }
            }) { Text(stationCopy("Πρόβα 0 κλήσεων", "0-call rehearsal")) }
        }
        rehearsalSummary?.let { Text(it, color = GlacialCyan, fontSize = 12.sp) }
        Text(
            stationCopy(
                "Σε αυστηρή λειτουργία σταματούν όλες οι κλήσεις CaveFM (cloud/LAN AI, OAuth, Spotify, ICY, RSS, καιρός, εξώφυλλα, webhook, remote, metrics). Δεν επηρεάζει ρυθμίσεις Android ή εφαρμογές τρίτων (π.χ. Spotify/cloud SAF).",
                "Strict offline stops all CaveFM network calls & bridges. Does not alter Android network settings or third-party apps (e.g. Spotify/cloud SAF providers).",
            ),
            fontSize = 11.sp,
            color = TextMuted,
        )
    }
}
