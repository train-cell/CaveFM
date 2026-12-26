package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.cavefm.audio.dsp.TalkoverBedStyle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.GeocodedCity
import com.cavefm.radio.OpenMeteoGeocoder
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.formatClock
import com.cavefm.ui.remaining
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable internal fun StationTuning(
    graph: AppContainer,
    s: StationSettings,
) {
    val scope = rememberCoroutineScope()
    val timer = graph.storage.scheduleController
    var remaining by remember { mutableStateOf(timer.sleepRemainingMs()) }
    LaunchedEffect(timer) {
        while (true) {
            remaining = timer.sleepRemainingMs()
            delay(1000)
        }
    }
    CaveCard {
        Text("Sleep timer", fontWeight = FontWeight.Bold)
        Text("Stops Cave FM. Local playback fades over the final 30 seconds. External players keep their own volume.", color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(15, 30, 60).forEach { m ->
                CaveChip("$m min", false) {
                    timer.sleep(m)
                    remaining = timer.sleepRemainingMs()
                }
            }
            remaining?.let { ms ->
                CaveChip(formatClock(ms) + " ×", true) {
                    timer.sleep(0)
                    remaining = null
                }
            }
        }
        Text("Talkover bed · Pause and resume", color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TalkoverBedStyle.entries.forEach { bed ->
                CaveChip(
                    bed.name.replace('_', ' '),
                    s.talkoverBedStyle == bed.name,
                ) { graph.settingsRepo.update { it.copy(talkoverBedStyle = bed.name) } }
            }
        }
    }
    var q by rememberSaveable { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<GeocodedCity>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    CaveCard {
        Text("Weather · ${s.city}", fontWeight = FontWeight.Bold)
        OutlinedTextField(q, {
            q = it.take(100)
            matches = emptyList()
        }, label = { Text("City search · Open-Meteo") })
        TextButton(enabled = q.trim().length >= 2 && !s.offlineStrict, onClick = {
            val entered = q
            scope.launch {
                status = "Searching…"
                val result =
                    runCatching {
                        OpenMeteoGeocoder(
                            graph.http,
                            offlineStrict = { graph.settingsRepo.settings.value.offlineStrict },
                        ).search(entered)
                    }
                if (entered == q) {
                    matches = result.getOrNull().orEmpty()
                    status =
                        when {
                            result.isFailure -> "Search unavailable"
                            matches.isEmpty() -> "No locations found"
                            else -> "Choose a location to apply"
                        }
                } else {
                    status = ""
                }
            }
        }) { Text(if (s.offlineStrict) "Offline strict (blocked)" else "Find city") }
        if (status.isNotBlank())Text(status, color = TextMuted)
        matches.take(6).forEach { city ->
            TextButton(onClick = {
                graph.settingsRepo.update { it.copy(city = city.name, lat = city.latitude, lon = city.longitude) }
                matches = emptyList()
                status = "Location saved. Station timezone unchanged."
            }) { Text("${city.name} · ${city.country}  /  ${city.timezone}") }
        }
    }
}
