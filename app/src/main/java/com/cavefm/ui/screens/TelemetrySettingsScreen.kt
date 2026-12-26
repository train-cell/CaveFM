package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.KeyValue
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
    offlineFallbacksPrepared: Int = offlineFallbacks,
    offlineFallbacksCancelled: Int = 0,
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
    initialTab: String? = null,
    vaultFocus: String? = null,
    vaultFocusNonce: Long = 0L,
    onBack: (() -> Unit)? = null,
    broadcastUptimeSec: Long = 0L,
    confirmedPlaybackSec: Long = 0L,
    sessionHits: Int = 0,
    sessionEligible: Int = 0,
    queueDrops: Map<String, Int> = emptyMap(),
) {
    var newKey by remember { mutableStateOf("") }
    var clientIdInput by remember(spotifyClientId) { mutableStateOf(spotifyClientId) }
    var selected by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(initialTab ?: if (vaultFocus != null) "Vault" else "Health")
    }
    val geminiRequester = remember { FocusRequester() }
    val spotifyRequester = remember { FocusRequester() }

    // FIX-03: Every explicit navigation to Vault/Tuning updates the active sub-tab and focuses the requested field.
    LaunchedEffect(vaultFocusNonce, initialTab, vaultFocus) {
        if (vaultFocusNonce > 0L) {
            selected = initialTab ?: if (vaultFocus != null) "Vault" else selected
        }
    }
    LaunchedEffect(selected, vaultFocus, vaultFocusNonce) {
        if (selected == "Vault" && vaultFocusNonce > 0L) {
            runCatching {
                when (vaultFocus) {
                    "spotify" -> spotifyRequester.requestFocus()
                    "gemini" -> geminiRequester.requestFocus()
                }
            }
        }
    }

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
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onBack?.let { back ->
                TextButton(onClick = back, modifier = Modifier.heightIn(min = 48.dp)) { Text(stationCopy("Πίσω", "Back")) }
            }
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
                        KeyValue("Memory RSS / Heap", "${device.memoryRssMb} / ${device.heapMb} MB")
                        KeyValue("Process uptime", "${device.uptimeSec / 3600}h ${(device.uptimeSec % 3600) / 60}m")
                        KeyValue("Broadcast / Playback", "${broadcastUptimeSec / 60}m / ${confirmedPlaybackSec / 60}m")
                        device.btSpeakerName?.let { KeyValue("BT Speaker", it, MonitoringEmerald) }
                        if (queueDrops.isNotEmpty()) {
                            Text("Telemetry gap detected: $queueDrops", color = ArmedAmber, fontSize = 12.sp)
                        }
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
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = onVerifyKeys) {
                                Text(stationCopy("Έλεγχος κλειδιών τώρα", "Verify Keys Now"))
                            }
                            Text(
                                stationCopy("${geminiKeys.size} κλειδιά στο Keystore", "${geminiKeys.size} key(s) in Keystore"),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                    }
                }
                if (selected == "Health") {
                    CaveCard {
                        Text("PIPELINE LATENCIES & SLA (SESSION)", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                        KeyValue("LLM p50 / p95 (n=${llm.count})", "${llm.p50} / ${llm.p95} ms")
                        KeyValue("TTS p50 / p95 (n=${tts.count})", "${tts.p50} / ${tts.p95} ms")
                        KeyValue("DSP p50 / p95 (n=${dsp.count})", "${dsp.p50} / ${dsp.p95} ms")
                        KeyValue("Spotify Poll p50 / p95 (n=${spotifyPoll.count})", "${spotifyPoll.p50} / ${spotifyPoll.p95} ms")
                        val slaLabel =
                            if (slaPercent.isNaN()) {
                                "—"
                            } else {
                                "${String.format(Locale.US, "%.1f", slaPercent)}% ($sessionHits/$sessionEligible)"
                            }
                        KeyValue("Ready before transition (session)", slaLabel, MonitoringEmerald)
                        KeyValue(
                            "Offline Fallbacks (aired / prep / canc.)",
                            "$offlineFallbacks / $offlineFallbacksPrepared / $offlineFallbacksCancelled",
                        )
                    }
                }
                if (selected == "Vault") {
                    VaultCredentialsCard(
                        vaultFocus = vaultFocus,
                        newKey = newKey,
                        onNewKey = { newKey = it },
                        geminiKeys = geminiKeys,
                        geminiRequester = geminiRequester,
                        spotifyRequester = spotifyRequester,
                        clientIdInput = clientIdInput,
                        onClientId = { clientIdInput = it },
                        spotifyClientId = spotifyClientId,
                        spotifyConnected = spotifyConnected,
                        spotifyUserName = spotifyUserName,
                        spotifyAuthError = spotifyAuthError,
                        onAddGeminiKey = {
                            onAddGeminiKey(it)
                            newKey = ""
                        },
                        onRemoveGeminiKey = { raw -> confirm = "Remove this key?" to { onRemoveGeminiKey(raw) } },
                        onSaveSpotifyClientId = onSaveSpotifyClientId,
                        onConnectSpotify = onConnectSpotify,
                        onDisconnectSpotify = { confirm = "Disconnect Spotify?" to onDisconnectSpotify },
                    )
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
