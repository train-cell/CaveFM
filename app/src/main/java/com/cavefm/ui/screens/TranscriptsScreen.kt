package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FILTERS =
    listOf(
        "ALL" to "All",
        "DEBUG" to "Debug Logs",
        "TRACK_BRIDGE" to "Live",
        "CALLER_BIT" to "Caller",
        "NEWS_BULLETIN" to "News",
        "LISTENER_SHOUTOUT" to "Shoutout",
        "PARODY_SKIT" to "Skit",
        "STINGER" to "Stinger",
        "OFFLINE_FALLBACK" to "Fallback",
    )

/** Real-time broadcast log with filter chips, live debug logs, split latencies & WAV replay. */
@Composable
fun TranscriptsScreen(
    entries: List<BroadcastLogEntity>,
    debugLogs: List<String> = emptyList(),
    onReplay: (BroadcastLogEntity) -> Unit,
    onShareLogs: () -> Unit = {},
) {
    var filter by remember { mutableStateOf("ALL") }
    val visible = remember(entries, filter) { if (filter == "ALL") entries else entries.filter { it.segmentType == filter } }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) { ScreenHeading("Transcripts & Logs", "Broadcast log, replay & redacted engine logs") }
            TextButton(onClick = onShareLogs) { Text("Share Logs") }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(FILTERS) { (key, label) ->
                val selected = filter == key
                Text(
                    label,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) GlacialCyan else TextMuted,
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(if (selected) CavernCobalt.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surface)
                            .clickable { filter = key }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        if (filter == "DEBUG") {
            if (debugLogs.isEmpty()) {
                StudioCard { Text("No debug log lines yet.", color = TextMuted, fontSize = 13.sp) }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(debugLogs.asReversed()) { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = TextMuted)
                    }
                }
            }
        } else if (visible.isEmpty()) {
            StudioCard {
                Text("No segments aired yet for this filter.", color = TextMuted, fontSize = 13.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(visible, key = { it.id }) { entry ->
                    val canReplay = entry.audioFilePath?.let { File(it).exists() } == true
                    StudioCard {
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
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "LLM ${entry.llmMs}ms • TTS ${entry.ttsMs}ms • DSP ${entry.dspMs}ms • ${entry.llmModel}/${entry.llmKeyId}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMuted,
                                )
                                TextButton(onClick = { onReplay(entry) }, enabled = canReplay) {
                                    Text(if (canReplay) "Replay Audio" else "Cache Evicted")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun personaAccent(name: String): Color =
    when (name.lowercase()) {
        "static" -> GlacialCyan
        "vex" -> CavernCobalt
        "echo" -> MonitoringEmerald
        else -> ArmedAmber
    }
