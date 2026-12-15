package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.maskCredential
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import java.util.Locale

/** Observability, 24/7 device hardware safety, encrypted BYOK credentials & station config. */
@Composable
fun TelemetrySettingsScreen(
    repo: com.cavefm.data.repo.SettingsRepository,
    health: @Composable () -> Unit,
    device: DeviceHealth,
    llm: LatencyStats,
    tts: LatencyStats,
    dsp: LatencyStats,
    spotifyPoll: LatencyStats,
    nowEpochMs: Long,
    slaPercent: Float,
    offlineFallbacks: Int,
    keyMetrics: List<KeyModelMetrics>,
    verifyResults: List<KeyVerifyResult>,
    settings: StationSettings,
    geminiKeys: List<String>,
    spotifyClientId: String,
    spotifyConnected: Boolean,
    spotifyUserName: String?,
    spotifyAuthError: String?,
    onVerifyKeys: () -> Unit,
    onAddGeminiKey: (String) -> Unit,
    onRemoveGeminiKey: (String) -> Unit,
    onSaveSpotifyClientId: (String) -> Unit,
    onConnectSpotify: (String, Boolean) -> Unit,
    onDisconnectSpotify: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
    onModelsChanged: () -> Unit,
    onExport: () -> String,
    onImport: (String) -> Boolean,
    onShareDiagnostics: () -> Unit,
    onClearCache: () -> Unit,
    tuningExtras: @Composable () -> Unit = {},
    healthExtras: @Composable () -> Unit = {},
) {
    var newKey by remember { mutableStateOf("") }
    var clientIdInput by remember(spotifyClientId) { mutableStateOf(spotifyClientId) }

    var selected by androidx.compose.runtime.saveable
        .rememberSaveable { mutableStateOf("Health") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    confirm?.let { (action, run) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(action) },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = {
                    confirm = null
                    run()
                }) { Text("Confirm") }
            },
        )
    }
    val holder =
        androidx.compose.runtime.saveable
            .rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize().stationSurface().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Health", "Vault", "Tuning").forEach { tab ->
                com.cavefm.ui.components
                    .CaveChip(tab, selected == tab) { selected = tab }
            }
        }
        holder.SaveableStateProvider(selected) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (selected == "Health") {
                    health()
                    healthExtras()

                    CaveCard {
                        Text("DEVICE HARDWARE", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                        KeyValue("Battery", "${device.batteryPct}% • ${device.chargingSource}")
                        val tempColor =
                            when {
                                device.batteryTempC >= 42f -> BroadcastCrimson
                                device.batteryTempC >= 38f -> ArmedAmber
                                else -> MonitoringEmerald
                            }
                        KeyValue("Battery Temp", "${String.format(Locale.US, "%.1f", device.batteryTempC)}°C", tempColor)
                        if (device.batteryTempC >= 42f) {
                            Text("THERMAL WARNING — cool phone, use 5W–10W slow charger", color = BroadcastCrimson, fontSize = 12.sp)
                        }
                        KeyValue("Free Disk", "${device.diskFreeMb} MB")
                        KeyValue("Breaks Cache", "${device.cacheMb} MB / ${device.cacheFiles} files")
                        KeyValue("Probe uptime", "${device.uptimeSec / 3600}h ${(device.uptimeSec % 3600) / 60}m")
                        device.btSpeakerName?.let { KeyValue("BT Speaker", it, MonitoringEmerald) }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { confirm = "Clear inactive cache?" to onClearCache }) { Text("Clear Cache") }
                            TextButton(onClick = onRequestBatteryExemption) { Text("Doze") }
                            TextButton(onClick = onOpenAppSettings) { Text("App Battery") }
                        }
                    }
                }
                if (selected != "Tuning") {
                    CaveCard {
                        Text("GEMINI KEY & MODEL HEALTH", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                        keyMetrics.forEach { m ->
                            val cdSec = ((m.cooldownUntilEpochMs - nowEpochMs) / 1000L).coerceAtLeast(0L)
                            val status = if (cdSec > 0L) "CD ${cdSec}s" else "OK"
                            val color = if (cdSec > 0L) ArmedAmber else MonitoringEmerald
                            KeyValue(
                                "${m.keyId} / ${m.modelName}",
                                "$status • ok ${m.successCount} • 429m ${m.error429Rpm} • 429d ${m.error429Rpd}",
                                color,
                            )
                        }
                        verifyResults.forEach { r ->
                            KeyValue(r.keyId, r.detail, if (r.ok) MonitoringEmerald else BroadcastCrimson)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = onVerifyKeys) { Text("Verify Keys Now") }
                            Text("${geminiKeys.size} key(s) in Keystore", fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
                if (selected == "Health") {
                    CaveCard {
                        Text("PIPELINE LATENCIES & SLA", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                        KeyValue("LLM p50 / p95", "${llm.p50} / ${llm.p95} ms")
                        KeyValue("TTS p50 / p95", "${tts.p50} / ${tts.p95} ms")
                        KeyValue("DSP p50 / p95", "${dsp.p50} / ${dsp.p95} ms")
                        KeyValue("Spotify Poll p50 / p95", "${spotifyPoll.p50} / ${spotifyPoll.p95} ms")
                        KeyValue(
                            "Ready before transition",
                            if (slaPercent.isNaN()) "—" else "${String.format(Locale.US, "%.1f", slaPercent)}%",
                            MonitoringEmerald,
                        )
                        KeyValue("Offline Fallbacks", "$offlineFallbacks")
                    }
                }
                if (selected == "Vault") {
                    CaveCard {
                        Text("ENCRYPTED CREDENTIALS (AES-256-GCM)", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                        OutlinedTextField(
                            value = newKey,
                            visualTransformation =
                                androidx.compose.ui.text.input
                                    .PasswordVisualTransformation(),
                            onValueChange = { newKey = it },
                            label = { Text("Add Gemini API Key (header-only auth)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Button(
                            enabled = newKey.isNotBlank(),
                            onClick = {
                                onAddGeminiKey(newKey.trim())
                                newKey = ""
                            },
                        ) { Text("Add Key") }
                        geminiKeys.forEachIndexed { idx, raw ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "key_$idx  ${maskCredential(raw)}",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { confirm = "Remove this key?" to { onRemoveGeminiKey(raw) } },
                                ) { Text("Remove", color = BroadcastCrimson) }
                            }
                        }
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("Spotify Client ID (PKCE, no secret)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            trailingIcon = {
                                TextButton(onClick = { onSaveSpotifyClientId(clientIdInput) }) { Text("Save") }
                            },
                        )
                        if (spotifyClientId.isNotBlank()) {
                            Text("Saved Client ID: ${maskCredential(spotifyClientId)}", fontSize = 11.sp, color = MonitoringEmerald)
                        }
                        Text("Redirect URI: cavefm://spotify-callback", fontSize = 11.sp, color = TextMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { onConnectSpotify(clientIdInput, true) },
                                enabled = !spotifyConnected && clientIdInput.isNotBlank(),
                            ) { Text("Connect (App)") }
                            TextButton(
                                onClick = { onConnectSpotify(clientIdInput, false) },
                                enabled = !spotifyConnected && clientIdInput.isNotBlank(),
                            ) { Text("Browser") }
                            Button(
                                onClick = { confirm = "Disconnect Spotify?" to onDisconnectSpotify },
                                enabled = spotifyConnected,
                            ) { Text("Disconnect") }
                        }
                        Text(
                            if (spotifyConnected) {
                                "Spotify: connected${spotifyUserName?.let {
                                    " ($it)"
                                }.orEmpty()}"
                            } else {
                                "Spotify: not connected"
                            },
                            fontSize = 12.sp,
                            color = if (spotifyConnected) MonitoringEmerald else TextMuted,
                        )
                        spotifyAuthError?.let { err ->
                            Text("Auth error: $err", fontSize = 11.sp, color = BroadcastCrimson)
                        }
                    }

                    TransferSettings(repo, onModelsChanged, onExport, onImport, onShareDiagnostics)
                }
                if (selected == "Tuning") {
                    SettingsTuningSection(settings, onUpdateSettings, onModelsChanged)
                    tuningExtras()
                }
            }
        }
    }
}
