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
