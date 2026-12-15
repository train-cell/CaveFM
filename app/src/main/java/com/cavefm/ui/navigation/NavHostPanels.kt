package com.cavefm.ui.navigation

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.telemetry.DoctorReport
import com.cavefm.ui.screens.HomeLabAndScheduleCard
import com.cavefm.ui.screens.OnboardingWizard
import com.cavefm.ui.screens.StationDoctorCard
import com.cavefm.ui.screens.StationHealth
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemUiState
import com.cavefm.ui.viewmodel.SystemViewModel
import kotlinx.coroutines.launch
import java.io.File

/** First-run wizard gate; renders only while onboarding has not been completed or skipped. */
@Composable
fun OnboardingGate(
    hasKeys: Boolean,
    spotifyConnected: Boolean,
    onStartDemo: () -> Unit,
    onOpenVault: () -> Unit,
    onBuildStarterAssets: () -> Unit,
    onComplete: () -> Unit,
) {
    OnboardingWizard(
        hasKeys = hasKeys,
        spotifyConnected = spotifyConnected,
        onStartDemo = onStartDemo,
        onOpenVault = onOpenVault,
        onBuildStarterAssets = onBuildStarterAssets,
        onComplete = onComplete,
    )
}

/** System tab: health, vault and tuning wiring plus Station Doctor and home-lab cards. */
@Composable
fun SystemTabPanel(
    context: Context,
    container: AppContainer,
    stationState: StationUiState,
    telemetry: TelemetrySnapshot,
    settings: StationSettings,
    systemState: SystemUiState,
    systemVm: SystemViewModel,
    studioVm: StudioViewModel,
    spotifyConnected: Boolean,
    spotifyAuthError: String?,
    connectSpotify: (String?, Boolean) -> Unit,
    doctorReport: DoctorReport?,
    onDoctorReport: (DoctorReport?) -> Unit,
    onRelaunchOnboarding: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val share = remember { mutableStateOf<String?>(null) }
    share.value?.let { preview ->
        AlertDialog(
            onDismissRequest = { share.value = null },
            title = { Text("Share diagnostics") },
            text = { Text(preview) },
            confirmButton = {
                TextButton(onClick = {
                    share.value = null
                    ConsoleActions.shareDiagnostics(context, preview)
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { share.value = null }) { Text("Cancel") } },
        )
    }
    TelemetrySettingsScreen(
        repo = container.settingsRepo,
        health = { StationHealth(container, stationState) },
        device = telemetry.device,
        llm = telemetry.llm,
        tts = telemetry.tts,
        dsp = telemetry.dsp,
        spotifyPoll = telemetry.spotifyPoll,
        nowEpochMs = container.clock.epochMillis(),
        slaPercent = telemetry.preGenSlaPercent,
        offlineFallbacks = telemetry.offlineFallbacks,
        keyMetrics = telemetry.keyMetrics,
        verifyResults = systemState.verifyResults,
        settings = settings,
        geminiKeys = systemState.geminiKeys,
        spotifyClientId = systemState.spotifyClientId,
        spotifyConnected = spotifyConnected,
        spotifyUserName = systemState.spotifyUserName,
        spotifyAuthError = spotifyAuthError,
        onVerifyKeys = systemVm::verifyKeys,
        onAddGeminiKey = systemVm::addGeminiKey,
        onRemoveGeminiKey = systemVm::removeGeminiKey,
        onSaveSpotifyClientId = systemVm::saveSpotifyClientId,
        onConnectSpotify = { inlineClientId, preferApp -> connectSpotify(inlineClientId, preferApp) },
        onDisconnectSpotify = systemVm::disconnectSpotify,
        onRequestBatteryExemption = { ConsoleActions.requestBatteryExemption(context) },
        onOpenAppSettings = { ConsoleActions.openAppDetails(context) },
        onUpdateSettings = container.settingsRepo::update,
        onModelsChanged = container::refreshKeys,
        onExport = container.settingsRepo::exportJson,
        onImport = container.settingsRepo::importJson,
        onShareDiagnostics = { share.value = ConsoleActions.diagnostics(context, container, emptyList()) },
        onClearCache = systemVm::clearCache,
        healthExtras = {
            StationDoctorCard(
                report = doctorReport,
                onRunDoctor = {
                    scope.launch {
                        onDoctorReport(
                            NavWiringHelpers.runDoctor(
                                container,
                                settings,
                                telemetry.device,
                                spotifyConnected,
                                systemState.geminiKeys.size,
                            ),
                        )
                    }
                },
                onFixAction = { fix ->
                    NavWiringHelpers.applyDoctorFix(fix, context, studioVm, systemVm) {
                        connectSpotify(null, true)
                    }
                },
            )
        },
        tuningExtras = {
            com.cavefm.ui.screens
                .SourceControls(container, settings)
            com.cavefm.ui.screens
                .LinkSettings(container, settings)
            com.cavefm.ui.screens
                .StationTuning(container, settings)
            HomeLabAndScheduleCard(
                onCalibrate = { gain ->
                    scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                        val wav =
                            context.assets.open("demo/echo.wav").use {
                                com.cavefm.audio.dsp.WavCodec
                                    .decode(it.readBytes())
                            }
                        val factor = Math.pow(10.0, gain / 20.0).toFloat()
                        val pcm =
                            FloatArray(wav.sampleRate * 5) { i -> (wav.samples[i % wav.samples.size] / 32768f * factor).coerceIn(-1f, 1f) }
                        container.priorityGate.playPreview(pcm, wav.sampleRate)
                    }
                },
                settings = settings,
                onUpdateSettings = container.settingsRepo::update,
                onSelectSource = container.radio::selectMusicSource,
                onRelaunchOnboarding = onRelaunchOnboarding,
            )
        },
    )
}

/** Replay a saved or cached WAV through the shared output gate. */
suspend fun replayWav(
    container: AppContainer,
    entry: com.cavefm.data.db.BroadcastLogEntity,
) {
    (entry.savedPath ?: entry.audioFilePath)?.let { path ->
        ConsoleActions.playWavFile(container, File(path))
    }
}

@Composable internal fun HistoryPanel(
    container: AppContainer,
    settings: StationSettings,
    entries: List<com.cavefm.data.db.BroadcastLogEntity>,
    debugLogs: List<String>,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    com.cavefm.ui.screens.TranscriptsScreen(
        entries = entries,
        debugLogs = debugLogs,
        onReplay = { entry ->
            (entry.savedPath ?: entry.audioFilePath)?.let { path ->
                scope.launch { ConsoleActions.playWavFile(container, File(path)) }
            }
        },
        diagnostics = { ConsoleActions.diagnostics(context, container, it) },
        onSharePreview = { ConsoleActions.shareDiagnostics(context, it) },
        onShareWav = { entry -> (entry.savedPath ?: entry.audioFilePath)?.let { ConsoleActions.shareClip(context, File(it)) } },
        onBookmark = { entry -> scope.launch { NavWiringHelpers.toggleBookmark(container, entry) } },
        onShareQuote = { entry ->
            scope.launch { ConsoleActions.shareClip(context, NavWiringHelpers.exportQuoteCard(container, entry, settings)) }
        },
    )
}
