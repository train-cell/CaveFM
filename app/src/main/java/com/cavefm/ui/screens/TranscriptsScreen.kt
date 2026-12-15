package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FILTERS =
    listOf(
        "ALL" to "All",
        "SAVED" to "★ Saved",
        "DEBUG" to "Debug Logs",
        "TRACK_BRIDGE" to "Live",
        "CALLER_BIT" to "Caller",
        "NEWS_BULLETIN" to "News",
        "LISTENER_SHOUTOUT" to "Shoutout",
        "PARODY_SKIT" to "Skit",
        "STINGER" to "Stinger",
        "OFFLINE_FALLBACK" to "Fallback",
    )

/**
 * Transcripts, Hall of Fame bookmarks, and color-coded Debug Console (`UI-10`, `R11`, `A05`).
 * Zero filesystem checks during Compose composition: WAV availability is probed off main thread.
 */
@Composable
fun TranscriptsScreen(
    entries: List<BroadcastLogEntity>,
    debugLogs: List<String> = emptyList(),
    onReplay: (BroadcastLogEntity) -> Unit,
    onShareLogs: () -> Unit = {},
    diagnostics: (List<String>) -> String = { it.joinToString("\n") },
    onSharePreview: ((String) -> Unit)? = null,
    onShareWav: (BroadcastLogEntity) -> Unit = {},
    onBookmark: (BroadcastLogEntity) -> Unit = {},
    onShareQuote: (BroadcastLogEntity) -> Unit = {},
) {
    var filter by rememberSaveable { mutableStateOf("ALL") }
    var severityFilter by rememberSaveable { mutableStateOf("ALL") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pauseLogs by rememberSaveable { mutableStateOf(false) }
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var sharePreview by remember { mutableStateOf(false) }
    var replayableIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var frozenLogs by remember { mutableStateOf(debugLogs) }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(debugLogs, pauseLogs) {
        if (!pauseLogs) frozenLogs = debugLogs
    }
    LaunchedEffect(entries) {
        replayableIds =
            withContext(Dispatchers.IO) {
                entries
                    .filter { e ->
                        val p = e.savedPath ?: e.audioFilePath
                        !p.isNullOrBlank() && File(p).exists()
                    }.map { it.id }
                    .toSet()
            }
    }

    if (sharePreview) {
        var include by remember { mutableStateOf(false) }
        val visibleDebug = remember { filterDebugLines(frozenLogs, severityFilter, searchQuery) }
        val preview = remember(include) { diagnostics(if (include)visibleDebug.takeLast(40) else emptyList()) }
        AlertDialog(
            onDismissRequest = { sharePreview = false },
            title = { Text("Share redacted diagnostics") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CaveChip("Include filtered logs", include) { include = !include }
                    Text(preview, Modifier.verticalScroll(rememberScrollState()), fontSize = 12.sp)
                }
            },
            dismissButton = { TextButton(onClick = { sharePreview = false }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = {
                    sharePreview = false
                    onSharePreview?.invoke(preview) ?: onShareLogs()
                }) { Text("Share") }
            },
        )
    }

    val visible =
        remember(entries, filter) {
            when (filter) {
                "ALL" -> entries
                "SAVED" -> entries.filter { !it.savedPath.isNullOrBlank() }
                else -> entries.filter { it.segmentType == filter }
            }
        }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = Modifier.fillMaxSize().stationSurface().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) { ScreenHeading("Transcripts & Logs", "Broadcast log, Hall of Fame & debug console") }
            TextButton(onClick = { sharePreview = true }) { Text("Share Logs") }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(FILTERS) { (key, label) -> CaveChip(label, filter == key) { filter = key } }
        }
        if (filter == "DEBUG") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL", "W+", "E").forEach { sev -> CaveChip(sev, severityFilter == sev) { severityFilter = sev } }
                CaveChip(if (pauseLogs) "Resume" else "Pause", pauseLogs) { pauseLogs = !pauseLogs }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Filter debug logs / breakId") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val filteredDebug =
                remember(frozenLogs, severityFilter, searchQuery) { filterDebugLines(frozenLogs, severityFilter, searchQuery) }
            if (filteredDebug.isEmpty()) {
                CaveCard { Text("No matching debug log lines.", color = TextMuted, fontSize = 13.sp) }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filteredDebug.asReversed()) { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = logLevelColor(line))
                    }
                }
            }
        } else if (visible.isEmpty()) {
            CaveCard { Text("No segments aired yet for this filter.", color = TextMuted, fontSize = 13.sp) }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(visible, key = { it.id }) { entry ->
                    val canReplay = entry.id in replayableIds
                    val expanded = expandedId == entry.id
                    val saved = !entry.savedPath.isNullOrBlank()
                    CaveCard(Modifier.clickable { expandedId = if (expanded) null else entry.id }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.width(4.dp).height(76.dp).background(personaAccent(entry.personaName)))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth()) {
                                    Text(
                                        "${entry.personaName} • ${entry.segmentType.replace('_', ' ')}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = GlacialCyan,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "${timeFmt.format(
                                            Date(entry.createdAtEpochMs),
                                        )} • ${String.format(Locale.US, "%.1fs", entry.durationSec)}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = TextMuted,
                                    )
                                }
                                if (!entry.prevTrack.isNullOrBlank() || !entry.nextTrack.isNullOrBlank()) {
                                    Text(
                                        "${entry.prevTrack ?: "—"} → ${entry.nextTrack ?: "—"}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    entry.transcript.ifBlank { "(Pre-rendered audio asset)" },
                                    fontSize = 14.sp,
                                    maxLines = if (expanded) 40 else 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "LLM ${entry.llmMs}ms • TTS ${entry.ttsMs}ms • DSP ${entry.dspMs}ms • ${entry.llmModel}/${entry.llmKeyId}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMuted,
                                )
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = { onReplay(entry) }, enabled = canReplay) {
                                        Text(if (canReplay) "Replay Audio" else "Cache Evicted")
                                    }
                                    TextButton(onClick = { onBookmark(entry) }) {
                                        Text(if (saved) "★ Saved" else "☆ Save")
                                    }
                                    if (expanded && canReplay)TextButton(onClick = { onShareWav(entry) }) { Text("Share WAV") }
                                    if (expanded && entry.transcript.isNotBlank()) {
                                        TextButton(onClick = { clipboard.setText(AnnotatedString(entry.transcript)) }) { Text("Copy") }
                                        TextButton(onClick = { onShareQuote(entry) }) { Text("Card") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun filterDebugLines(
    lines: List<String>,
    severity: String,
    query: String,
): List<String> {
    val q = query.trim()
    return lines.filter { line ->
        val sevOk =
            when (severity) {
                "E" -> "[E]" in line
                "W+" -> "[W]" in line || "[E]" in line
                else -> true
            }
        sevOk && (q.isBlank() || line.contains(q, ignoreCase = true))
    }
}

private fun logLevelColor(line: String): Color =
    when {
        "[E]" in line -> BroadcastCrimson
        "[W]" in line -> ArmedAmber
        "[I]" in line -> GlacialCyan
        else -> TextMuted
    }

private fun personaAccent(name: String): Color =
    when (name.lowercase()) {
        "static" -> GlacialCyan
        "vex" -> CavernCobalt
        "echo" -> MonitoringEmerald
        else -> ArmedAmber
    }
