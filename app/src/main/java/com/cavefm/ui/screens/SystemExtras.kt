package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.CuratedRssPacks
import com.cavefm.radio.MusicSourceType
import com.cavefm.telemetry.CheckStatus
import com.cavefm.telemetry.DoctorFixAction
import com.cavefm.telemetry.DoctorReport
import com.cavefm.telemetry.WeeklyWrapped
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted
import java.util.Locale

/** Interactive Station Doctor self-test card (`TEL-11` / `A21`). */
@Composable
fun StationDoctorCard(
    report: DoctorReport?,
    onRunDoctor: () -> Unit,
    onFixAction: (DoctorFixAction) -> Unit,
) {
    CaveCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("STATION DOCTOR", style = MaterialTheme.typography.labelLarge, color = TextMuted)
            Button(onClick = onRunDoctor) { Text("Run Doctor") }
        }
        if (report == null) {
            Text(
                "Run a live preflight check across Doze, thermal, BT speaker, music auth, AI keys & offline assets.",
                color = TextMuted,
                fontSize = 12.sp,
            )
        } else {
            report.checks.forEach { check ->
                val color =
                    when (check.status) {
                        CheckStatus.PASS -> MonitoringEmerald
                        CheckStatus.WARN -> ArmedAmber
                        CheckStatus.FAIL -> BroadcastCrimson
                        CheckStatus.UNKNOWN -> TextMuted
                    }
                KeyValue(check.label, "${check.status.name} · ${check.detail}", color)
                if (check.fixAction != DoctorFixAction.NONE) {
                    TextButton(onClick = { onFixAction(check.fixAction) }) {
                        Text("Fix: ${check.fixAction.name.replace('_', ' ')}", fontSize = 11.sp, color = GlacialCyan)
                    }
                }
            }
        }
    }
}

/** Local Weekly CaveFM Wrapped Digest (`TEL-12`, FIX-20 gap-honest observed hours). */
@Composable
fun WeeklyWrappedCard(wrapped: WeeklyWrapped) {
    CaveCard {
        Text(
            stationCopy("ΕΒΔΟΜΑΔΙΑΙΑ ΣΥΝΟΨΗ (ΜΟΝΟ ΤΟΠΙΚΑ)", "WEEKLY WRAPPED (LOCAL ONLY)"),
            style = MaterialTheme.typography.labelLarge,
            color = TextMuted,
        )
        KeyValue(
            stationCopy("Χρόνος παρατήρησης (εκτ.)", "Observed time (est.)"),
            "${String.format(Locale.US, "%.1f", wrapped.serviceHours)} h",
        )
        KeyValue(
            stationCopy("Κενά καταγραφής", "Sampling gaps"),
            if (wrapped.gapCount == 0) "0" else "${wrapped.gapCount} (${wrapped.gapMinutes} min)",
            if (wrapped.gapCount > 0) ArmedAmber else MonitoringEmerald,
        )
        Text(
            stationCopy(
                "Εκτίμηση από περιοδικά δείγματα · δεν αποτελεί απόδειξη συνεχούς ήχου.",
                "Estimated from periodic samples · not proof of continuous audio playback.",
            ),
            fontSize = 11.sp,
            color = TextMuted,
        )
        KeyValue(
            stationCopy("Ομιλία DJ στον αέρα", "DJ voice aired"),
            "${String.format(Locale.US, "%.0f", wrapped.totalVoiceSeconds)} s (${wrapped.totalBreaks})",
        )
        KeyValue("Top DJ", wrapped.topDj, GlacialCyan)
        KeyValue("Fastest LLM", wrapped.fastestModel)
        KeyValue("Avg Temp", wrapped.avgTempC?.let { "${String.format(Locale.US, "%.1f", it)}°C" } ?: "—")
        if (wrapped.topArtists.isNotEmpty()) {
            Text("Top artists: ${wrapped.topArtists.joinToString()}", fontSize = 12.sp, color = TextMuted)
        }
    }
}

/**
 * Opt-In Home-Lab Bridges, Universal Sources, Curated RSS Packs, Quiet Hours,
 * Talkover Calibration & Wizard Relaunch (`FEA-01`, `FEA-02`, `FEA-07`, `FEA-08`, `FEA-12`, `FEA-14`, `FEA-15`).
 * Every inbound / external integration defaults strictly to OFF.
 */
@Composable
fun HomeLabAndScheduleCard(
    settings: StationSettings,
    onUpdateSettings: ((StationSettings) -> StationSettings) -> Unit,
    onSelectSource: (MusicSourceType) -> Unit,
    onRelaunchOnboarding: () -> Unit,
    onCalibrate: ((Float) -> Unit)? = null,
) {
    var calibGain by remember(settings.audio.voiceGainDb) { mutableFloatStateOf(settings.audio.voiceGainDb) }
    var lanUrl by remember(settings.localLanAi.baseUrl) { mutableStateOf(settings.localLanAi.baseUrl) }
    var lanModel by remember(settings.localLanAi.llmModel) { mutableStateOf(settings.localLanAi.llmModel) }

    CaveCard {
        Text("MUSIC SOURCE & PRIVACY", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MusicSourceType.entries.forEach { src ->
                CaveChip(src.name.replace('_', ' '), settings.musicSource == src.name) {
                    onUpdateSettings { it.copy(musicSource = src.name) }
                    onSelectSource(src)
                }
            }
        }
        CaveChip(
            "Share track metadata with AI: ${if (settings.allowSourceMetadataToAi) "ON" else "OFF"}",
            settings.allowSourceMetadataToAi,
        ) { onUpdateSettings { it.copy(allowSourceMetadataToAi = !it.allowSourceMetadataToAi) } }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CaveChip(
                stationCopy("Απόκρυψη τίτλων σε lock screen: ", "Hide lock-screen titles: ") +
                    if (settings.lockScreenHideTitles) "ON" else "OFF",
                settings.lockScreenHideTitles,
            ) { onUpdateSettings { it.copy(lockScreenHideTitles = !it.lockScreenHideTitles) } }
            CaveChip(
                stationCopy("ICY τοπικό εφεδρικό: ", "ICY local backup: ") + if (settings.icyFallbackEnabled) "ON" else "OFF",
                settings.icyFallbackEnabled,
            ) { onUpdateSettings { it.copy(icyFallbackEnabled = !it.icyFallbackEnabled) } }
        }
    }

    CaveCard {
        Text("CURATED RSS TOPIC PACKS", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CuratedRssPacks.categories.forEach { pack ->
                val active = pack.feeds.any { it in settings.rssFeeds }
                CaveChip(pack.label, active) {
                    onUpdateSettings { cur ->
                        val next =
                            if (active) {
                                cur.rssFeeds.filterNot { it in pack.feeds }
                            } else {
                                (cur.rssFeeds + pack.feeds).distinct()
                            }
                        cur.copy(rssFeeds = next)
                    }
                }
            }
        }
    }

    CaveCard {
        Text("HOME-LAB OPT-IN INTEGRATIONS (OFF BY DEFAULT)", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CaveChip("Local LAN AI", settings.localLanAi.enabled) {
                onUpdateSettings { it.copy(localLanAi = it.localLanAi.copy(enabled = !it.localLanAi.enabled)) }
            }
            CaveChip("LAN Metrics :10880", settings.lanMetricsEnabled) {
                onUpdateSettings { it.copy(lanMetricsEnabled = !it.lanMetricsEnabled) }
            }
            CaveChip("Couch Remote", settings.couchRemoteEnabled) {
                onUpdateSettings { it.copy(couchRemoteEnabled = !it.couchRemoteEnabled) }
            }
            CaveChip(stationCopy("Αφιερώσεις επισκεπτών", "Guest dedications"), settings.guestDedicationsEnabled) {
                onUpdateSettings { it.copy(guestDedicationsEnabled = !it.guestDedicationsEnabled) }
            }
            CaveChip("Webhook 5m", settings.webhookEnabled) {
                onUpdateSettings { it.copy(webhookEnabled = !it.webhookEnabled) }
            }
            CaveChip("Intent Automation", settings.automationEnabled) {
                onUpdateSettings { it.copy(automationEnabled = !it.automationEnabled) }
            }
        }
        if (settings.localLanAi.enabled) {
            val lan = settings.localLanAi
            CaveChip("Local only", lan.localOnly) { onUpdateSettings { it.copy(localLanAi = lan.copy(localOnly = !lan.localOnly)) } }
            if (!lan.localOnly) {
                CaveChip("Allow cloud fallback", lan.cloudFailoverEnabled) {
                    onUpdateSettings { it.copy(localLanAi = lan.copy(cloudFailoverEnabled = !lan.cloudFailoverEnabled)) }
                }
            }
            CaveChip("Local speech", lan.ttsEnabled) { onUpdateSettings { it.copy(localLanAi = lan.copy(ttsEnabled = !lan.ttsEnabled)) } }
            if (lan.ttsEnabled) {
                OutlinedTextField(
                    lan.ttsModel,
                    { model -> onUpdateSettings { it.copy(localLanAi = lan.copy(ttsModel = model.trim())) } },
                    label = { Text("LAN speech model") },
                    singleLine = true,
                )
            }

            OutlinedTextField(
                value = lanUrl,
                onValueChange = {
                    lanUrl = it
                    onUpdateSettings { s -> s.copy(localLanAi = s.localLanAi.copy(baseUrl = it.trim())) }
                },
                label = { Text("LAN Base URL (https://host:port)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = lanModel,
                onValueChange = {
                    lanModel = it
                    onUpdateSettings { s -> s.copy(localLanAi = s.localLanAi.copy(llmModel = it.trim())) }
                },
                label = { Text("LAN Model ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    CaveCard {
        Text("QUIET HOURS, OUTRO TALKOVER & CALIBRATION", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CaveChip("Quiet 02:30–08:00", settings.quietHoursEnabled) {
                onUpdateSettings { it.copy(quietHoursEnabled = !it.quietHoursEnabled) }
            }
            CaveChip("Morning 08:30", settings.morningWakeupEnabled) {
                onUpdateSettings { it.copy(morningWakeupEnabled = !it.morningWakeupEnabled) }
            }
            CaveChip("Outro Talkover <=10s", settings.outroTalkoverEnabled) {
                onUpdateSettings { it.copy(outroTalkoverEnabled = !it.outroTalkoverEnabled) }
            }
            CaveChip("Hourly 2-DJ Debate", settings.debateEnabled) {
                onUpdateSettings { it.copy(debateEnabled = !it.debateEnabled) }
            }
        }
        Text(
            "Talkover Gain Calibration: ${String.format(Locale.US, "%+.1f", calibGain)} dB",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
        if (onCalibrate != null)TextButton(onClick = { onCalibrate(calibGain) }) { Text("Listen for 5 seconds") }
        Slider(value = calibGain, onValueChange = { calibGain = it }, valueRange = -6f..6f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onUpdateSettings { it.copy(audio = it.audio.copy(voiceGainDb = calibGain)) } }) { Text("Save Gain") }
            TextButton(onClick = { calibGain = settings.audio.voiceGainDb }) { Text("Cancel") }
            TextButton(onClick = onRelaunchOnboarding) { Text("Setup Wizard") }
        }
    }
}
