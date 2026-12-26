package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cavefm.ui.components.CaveChip

@Composable internal fun DebugModules(
    selected: String,
    select: (String) -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("ALL", "Spotify", "LLM", "TTS", "Audition", "Break", "System").forEach { key ->
            CaveChip(if (key == "ALL")"All modules" else key, selected == key) { select(key) }
        }
    }
}

internal fun filterDebugLines(
    lines: List<String>,
    severity: String,
    query: String,
    module: String,
): List<String> {
    val q = query.trim()
    return lines.filter { line ->
        val sevOk =
            when (severity) {
                "E" -> "[E]" in line
                "W+" -> "[W]" in line || "[E]" in line
                else -> true
            }
        val origin = line.substringAfter("][", "").substringAfter("][", "").substringBefore("]")
        (module == "ALL" || origin == module) && sevOk && (q.isBlank() || line.contains(q, ignoreCase = true))
    }
}

@Composable
internal fun localizedLogFilter(
    key: String,
    enLabel: String,
): String =
    when (key) {
        "ALL" -> stationCopy("Όλα", enLabel)
        "SAVED" -> stationCopy("★ Αποθηκευμένα", enLabel)
        "DEBUG" -> stationCopy("Διάγνωση", enLabel)
        "TRACK_BRIDGE" -> stationCopy("Παρέμβαση", enLabel)
        "CALLER_BIT" -> stationCopy("Ακροατής", enLabel)
        "NEWS_BULLETIN" -> stationCopy("Ειδήσεις", enLabel)
        "LISTENER_SHOUTOUT" -> stationCopy("Αφιέρωση", enLabel)
        "PARODY_SKIT" -> stationCopy("Σκετς", enLabel)
        "STINGER" -> stationCopy("Σήμα", enLabel)
        "OFFLINE_FALLBACK" -> stationCopy("Εφεδρικό", enLabel)
        else -> enLabel
    }

internal fun logLevelColor(line: String): androidx.compose.ui.graphics.Color =
    when {
        "[E]" in line -> com.cavefm.ui.theme.BroadcastCrimson
        "[W]" in line -> com.cavefm.ui.theme.ArmedAmber
        "[I]" in line -> com.cavefm.ui.theme.GlacialCyan
        else -> com.cavefm.ui.theme.TextMuted
    }

internal fun personaAccent(name: String): androidx.compose.ui.graphics.Color =
    when (name.lowercase()) {
        "static" -> com.cavefm.ui.theme.GlacialCyan
        "vex" -> com.cavefm.ui.theme.CavernCobalt
        "echo" -> com.cavefm.ui.theme.MonitoringEmerald
        else -> com.cavefm.ui.theme.ArmedAmber
    }
