package com.cavefm.ui.navigation

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.MusicSourceType
import com.cavefm.telemetry.DoctorFixAction
import com.cavefm.telemetry.DoctorInput
import com.cavefm.telemetry.DoctorReport
import com.cavefm.telemetry.ProductionPreview
import com.cavefm.telemetry.StationDoctor
import com.cavefm.ui.screens.OnboardingWizard
import com.cavefm.ui.viewmodel.StationViewModel
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Keeps [CaveFmNavHost] lean by isolating non-routing IO, doctor wiring, and onboarding destination. */
internal object NavWiringHelpers {
    suspend fun runDoctor(
        container: AppContainer,
        settings: StationSettings,
        device: DeviceHealth,
        spotifyConnected: Boolean,
        keyCount: Int,
    ): DoctorReport =
        withContext(Dispatchers.IO) {
            val assets = container.assetFactory.inspectAll()
            val src = runCatching { MusicSourceType.valueOf(settings.musicSource) }.getOrDefault(MusicSourceType.SPOTIFY)
            StationDoctor.diagnose(
                DoctorInput(
                    dozeExempt = container.dozeExempt(),
                    batteryCapSupported = false,
                    device = device,
                    sourceType = src,
                    spotifyConnected = spotifyConnected,
                    geminiKeyCount = keyCount,
                    assets = assets,
                ),
            )
        }

    fun applyDoctorFix(
        fix: DoctorFixAction,
        context: Context,
        studioVm: StudioViewModel,
        systemVm: SystemViewModel,
        onOpenVault: (String?) -> Unit = {},
        onReconnectSpotify: () -> Unit,
    ) {
        when (fix) {
            DoctorFixAction.REQUEST_DOZE -> ConsoleActions.requestBatteryExemption(context)
            DoctorFixAction.RECONNECT_SPOTIFY -> onReconnectSpotify()
            DoctorFixAction.REBUILD_ASSETS -> studioVm.repair()
            DoctorFixAction.CLEAR_CACHE -> systemVm.clearCache()
            DoctorFixAction.OPEN_BT_SETTINGS ->
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
                )
            DoctorFixAction.CHECK_CHARGER -> ConsoleActions.openAppDetails(context)
            // FIX-03: OPEN_VAULT navigates to Vault form with Gemini focus; zero network verify calls.
            DoctorFixAction.OPEN_VAULT -> onOpenVault("gemini")
            DoctorFixAction.NONE -> Unit
        }
    }

    suspend fun toggleBookmark(
        container: AppContainer,
        entry: BroadcastLogEntity,
    ) = withContext(Dispatchers.IO) {
        val saved =
            if (entry.savedPath.isNullOrBlank()) {
                container.storage.hallOfFame
                    .bookmarkClip(entry.breakId ?: "log_${entry.id}", entry.audioFilePath?.let(::File))
                    ?.path
            } else {
                container.storage.hallOfFame.removeBookmark(entry.savedPath)
                null
            }
        container.db.ledger().save(entry.id, saved)
    }

    suspend fun exportQuoteCard(
        container: AppContainer,
        entry: BroadcastLogEntity,
        settings: StationSettings,
    ) = withContext(Dispatchers.IO) {
        container.storage.hallOfFame.exportQuoteCardSvg(
            entry.breakId ?: "log_${entry.id}",
            entry.personaName,
            entry.transcript,
            "${settings.stationName} ${settings.frequency}",
        )
    }

    fun handleAlertFix(
        alert: StationAlert,
        systemVm: SystemViewModel,
        onReconnectSpotify: () -> Unit,
        onOpenVault: (String?) -> Unit,
        onOpenSettings: () -> Unit,
    ) {
        when (alert) {
            is StationAlert.SpotifyReauthRequired -> onReconnectSpotify()
            is StationAlert.KeyInvalid -> onOpenVault("gemini")
            is StationAlert.DiskLow -> systemVm.clearCache()
            else -> onOpenSettings()
        }
    }

    /** FIX-01 & FIX-04: Onboarding destination rendered INSIDE NavHost with real SAF picker & zero-call preview. */
    @Composable
    fun OnboardingRoute(
        container: AppContainer,
        vm: StationViewModel,
        hasKeys: Boolean,
        spotifyConnected: Boolean,
        onOpenVault: (String?) -> Unit,
        onOpenStudioWithPreview: () -> Unit,
        onEnterStudio: () -> Unit,
        onConnectSpotify: () -> Unit,
        onOtherSources: () -> Unit,
        onDoneToOnAir: () -> Unit,
    ) {
        val ctx = LocalContext.current
        val greek =
            androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                .language == "el"
        val scope = rememberCoroutineScope()
        var folderFeedback by remember { mutableStateOf<String?>(null) }
        val folderPicker =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) {
                    scope.launch {
                        folderFeedback =
                            runCatching {
                                val track =
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        val s = container.settingsRepo.settings.value
                                        container.radio.localFolderSource.selectFolder(uri.toString(), s.allowSourceMetadataToAi)
                                        container.radio.localFolderSource.state()
                                    }
                                container.settingsRepo.update {
                                    it.copy(
                                        musicSource = MusicSourceType.LOCAL_FOLDER.name,
                                        onboardingCompleted = true,
                                    )
                                }
                                container.radio.selectMusicSource(MusicSourceType.LOCAL_FOLDER)
                                track?.name?.let { "✓ $it" }
                                    ?: if (greek) {
                                        "Ο φάκελος επιλέχθηκε (δεν βρέθηκαν αρχεία ήχου ακόμη)"
                                    } else {
                                        "Folder selected (no playable audio found yet)"
                                    }
                            }.getOrDefault(if (greek) "Η επιλογή φακέλου ακυρώθηκε" else "Folder access cancelled")
                    }
                }
            }
        OnboardingWizard(
            hasKeys = hasKeys,
            spotifyConnected = spotifyConnected,
            onStartDemo = {
                container.settingsRepo.update { it.copy(musicSource = "DEMO", onboardingCompleted = true) }
                container.radio.selectMusicSource(MusicSourceType.DEMO)
                container.radio.demoSource.start()
                vm.startStation()
            },
            onOpenVault = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onOpenVault("gemini")
            },
            onBuildStarterAssets = {
                // FIX-01 & NEW-19: Opens Studio preview first — ZERO calls until confirmed!
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onOpenStudioWithPreview()
            },
            onComplete = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onDoneToOnAir()
            },
            onPickFolder = { folderPicker.launch(null) },
            onConnectSpotify = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onConnectSpotify()
            },
            onOtherSources = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onOtherSources()
            },
            onEnterStudio = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onEnterStudio()
            },
            folderStatus = folderFeedback,
            starterPreview = {
                val est =
                    ProductionPreview.fromLocalState(
                        factory = container.assetFactory,
                        budget = container.storage.synthesisBudget.snapshot(),
                        settings = container.settingsRepo.settings.value,
                        hasCloudKeys = hasKeys,
                        greek = greek,
                    )
                ProductionPreview.render(est, greek = greek)
            },
        )
    }
}
