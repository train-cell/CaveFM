package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.canTrigger
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel

/** NEW-04: Stable shortcut IDs mapped to EL/EN labels; Start/Stop and repair stay fixed. */
internal val SHORTCUT_CATALOG = listOf("change_dj", "skit", "stinger", "force_break", "music_only", "kiosk", "demo")

internal fun normalizeShortcutId(raw: String): String =
    when (raw) {
        "Αλλαγή DJ", "Switch DJ", "change_dj" -> "change_dj"
        "Σκετς", "Skit", "skit" -> "skit"
        "Στίγκερ", "Σήμα", "Stinger", "stinger" -> "stinger"
        "Παρέμβαση", "Force break", "force_break" -> "force_break"
        "Μόνο μουσική 15m", "15m Quiet", "music_only" -> "music_only"
        "Kiosk", "kiosk" -> "kiosk"
        "Demo", "demo" -> "demo"
        else -> raw
    }

@Composable
internal fun shortcutLabel(id: String): String =
    when (normalizeShortcutId(id)) {
        "change_dj" -> stationCopy("Αλλαγή DJ", "Switch DJ")
        "skit" -> stringResource(R.string.skit)
        "stinger" -> stringResource(R.string.stinger)
        "force_break" -> stringResource(R.string.force_break)
        "music_only" -> stationCopy("Μόνο μουσική 15λ", "15m Music only")
        "kiosk" -> "Kiosk"
        "demo" -> "Demo"
        else -> id
    }

/** NEW-04: Per-view shortcuts (max 3) with reorder, remove, reset and identical eligibility checks. */
@Composable
internal fun ShortcutsBarAndDialog(
    producer: Boolean,
    settings: StationSettings,
    state: StationUiState,
    isQuiet: Boolean,
    vm: StationViewModel,
    onShortcut: ((String) -> Unit)?,
) {
    var edit by rememberSaveable { mutableStateOf(false) }
    val rawShortcuts = if (producer) settings.shortcutsProducer else settings.shortcutsListener
    val shortcuts = remember(rawShortcuts) { rawShortcuts.map(::normalizeShortcutId).distinct().take(3) }
    val triggerAllowed = state.canTrigger(settings.musicSource, isQuiet)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shortcuts.forEach { key ->
            val needsLiveTrigger = key in setOf("skit", "stinger", "force_break")
            val blocked = needsLiveTrigger && !triggerAllowed
            val baseLabel = shortcutLabel(key)
            val chipLabel =
                if (blocked && settings.musicSource == "DEMO") {
                    "$baseLabel · Demo"
                } else if (blocked) {
                    "$baseLabel · —"
                } else {
                    baseLabel
                }
            CaveChip(chipLabel, false) {
                if (!blocked) onShortcut?.invoke(key)
            }
        }
        TextButton(onClick = { edit = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (shortcuts.isEmpty()) R.string.shortcuts_add else R.string.shortcuts_edit))
        }
    }
    if (edit) {
        AlertDialog(
            onDismissRequest = { edit = false },
            title = {
                Text(
                    stationCopy("Συντομεύσεις · ", "Shortcuts · ") +
                        stringResource(if (producer) R.string.mode_producer else R.string.mode_listener),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (shortcuts.isNotEmpty()) {
                        shortcuts.forEachIndexed { idx, key ->
                            val lbl = shortcutLabel(key)
                            val moveUpDesc = stationCopy("Μετακίνηση $lbl επάνω", "Move $lbl up")
                            val moveDownDesc = stationCopy("Μετακίνηση $lbl κάτω", "Move $lbl down")
                            val removeDesc = stationCopy("Αφαίρεση $lbl", "Remove $lbl")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("${idx + 1}. $lbl", Modifier.weight(1f))
                                TextButton(
                                    onClick = { vm.moveShortcut(producer, key, -1) },
                                    enabled = idx > 0,
                                    modifier = Modifier.semantics { contentDescription = moveUpDesc },
                                ) { Text("↑") }
                                TextButton(
                                    onClick = { vm.moveShortcut(producer, key, 1) },
                                    enabled = idx < shortcuts.lastIndex,
                                    modifier = Modifier.semantics { contentDescription = moveDownDesc },
                                ) { Text("↓") }
                                TextButton(
                                    onClick = {
                                        val next = shortcuts - key
                                        if (producer) vm.setShortcutsProducer(next) else vm.setShortcutsListener(next)
                                    },
                                    modifier = Modifier.semantics { contentDescription = removeDesc },
                                ) { Text("×") }
                            }
                        }
                    }
                    SHORTCUT_CATALOG.forEach { key ->
                        val on = shortcuts.contains(key)
                        CaveChip(shortcutLabel(key), on) {
                            val next = if (on) shortcuts - key else (shortcuts + key).takeLast(3)
                            if (producer) vm.setShortcutsProducer(next) else vm.setShortcutsListener(next)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.resetShortcuts(producer) }) { Text(stationCopy("Επαναφορά", "Reset")) }
            },
            confirmButton = { TextButton(onClick = { edit = false }) { Text(stationCopy("Τέλος", "Done")) } },
        )
    }
}

/** NEW-06: Quick source switcher & favorite sources on On Air with URI-aware active state & undo. */
@Composable
internal fun FavoriteSourcesBar(
    settings: StationSettings,
    activeFolderUri: String,
    previousSource: FavoriteSource?,
    favoriteNotice: String?,
    onSelectFavorite: (FavoriteSource) -> Unit,
    onSaveCurrentFavorite: (String) -> Unit,
    onRenameFavorite: (Int, String) -> Unit,
    onDeleteFavorite: (Int) -> Unit,
    onUndoSource: () -> Unit,
) {
    var manage by rememberSaveable { mutableStateOf(false) }
    var renameIdx by remember { mutableStateOf<Int?>(null) }
    var renameText by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            previousSource?.let { prev ->
                CaveChip(stationCopy("Αναίρεση → ${prev.name}", "Undo → ${prev.name}"), false, onUndoSource)
            }
            settings.favoriteSources.forEach { fav ->
                val active =
                    settings.musicSource == fav.type &&
                        when {
                            fav.uri.isBlank() -> true
                            fav.type == "LOCAL_FOLDER" -> fav.uri == activeFolderUri
                            fav.type == "ICY_STREAM" -> fav.uri == settings.icyStreamUrl
                            else -> true
                        }
                CaveChip(fav.name, active) { onSelectFavorite(fav) }
            }
            TextButton(onClick = { manage = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stationCopy("Πηγές", "Sources"))
            }
        }
        favoriteNotice?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = ArmedAmber)
        }
    }
    if (manage) {
        AlertDialog(
            onDismissRequest = { manage = false },
            title = { Text(stationCopy("Αγαπημένες πηγές", "Favorite sources")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveCurrentFavorite(settings.musicSource.replace('_', ' ')) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stationCopy("Αποθήκευση τρέχουσας πηγής", "Save current source")) }
                    settings.favoriteSources.forEachIndexed { idx, fav ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${fav.name} (${fav.type})", Modifier.weight(1f))
                            TextButton(onClick = {
                                renameIdx = idx
                                renameText = fav.name
                            }) { Text(stationCopy("Όνομα", "Rename")) }
                            TextButton(onClick = { onDeleteFavorite(idx) }) { Text("×") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manage = false }) { Text(stationCopy("Κλείσιμο", "Close")) } },
        )
    }
    renameIdx?.let { idx ->
        AlertDialog(
            onDismissRequest = { renameIdx = null },
            title = { Text(stationCopy("Μετονομασία πηγής", "Rename source")) },
            text = { OutlinedTextField(renameText, { renameText = it.take(32) }, singleLine = true) },
            confirmButton = {
                Button(onClick = {
                    if (renameText.isNotBlank()) onRenameFavorite(idx, renameText.trim())
                    renameIdx = null
                }) { Text(stationCopy("Αποθήκευση", "Save")) }
            },
            dismissButton = { TextButton(onClick = { renameIdx = null }) { Text(stringResource(R.string.cancel_action)) } },
        )
    }
}

/** NEW-13: Optional quick reaction chips on On Air for the last real non-demo break. */
@Composable
internal fun OnAirQuickFeedbackStrip(
    lastBreakId: String?,
    currentVote: String?,
    onVote: (String, String) -> Unit,
) {
    if (lastBreakId.isNullOrBlank()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stationCopy("Τελευταίος DJ:", "Last DJ:"), style = MaterialTheme.typography.labelMedium, color = TextMuted)
        CaveChip(stationCopy("Μου άρεσε", "Liked"), currentVote == "liked") { onVote(lastBreakId, "liked") }
        CaveChip(stationCopy("Πιο σύντομα", "Shorter"), currentVote == "shorter") { onVote(lastBreakId, "shorter") }
        CaveChip(stationCopy("Πιο αραιά", "Sparser"), currentVote == "sparser") { onVote(lastBreakId, "sparser") }
    }
}
