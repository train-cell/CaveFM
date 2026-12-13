package com.cavefm.ui.navigation

import android.content.Context
import androidx.compose.runtime.Composable
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.MusicSourceType
import com.cavefm.telemetry.DoctorFixAction
import com.cavefm.telemetry.DoctorInput
import com.cavefm.telemetry.DoctorReport
import com.cavefm.telemetry.StationDoctor
import com.cavefm.ui.screens.OnboardingWizard
import com.cavefm.ui.viewmodel.StationViewModel
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Keeps [CaveFmNavHost] lean by isolating non-routing IO and doctor wiring. */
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
        onReconnectSpotify: () -> Unit,
    ) {
        when (fix) {
            DoctorFixAction.REQUEST_DOZE -> ConsoleActions.requestBatteryExemption(context)
            DoctorFixAction.RECONNECT_SPOTIFY -> onReconnectSpotify()
            DoctorFixAction.REBUILD_ASSETS -> studioVm.repair()
            DoctorFixAction.CLEAR_CACHE -> systemVm.clearCache()
            DoctorFixAction.OPEN_BT_SETTINGS ->
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
                )
            DoctorFixAction.CHECK_CHARGER -> ConsoleActions.openAppDetails(context)
            DoctorFixAction.OPEN_VAULT -> systemVm.verifyKeys()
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
        onOpenSettings: () -> Unit,
    ) {
        when (alert) {
            is StationAlert.SpotifyReauthRequired -> onReconnectSpotify()
            is StationAlert.KeyInvalid -> systemVm.verifyKeys()
            is StationAlert.DiskLow -> systemVm.clearCache()
            else -> onOpenSettings()
        }
    }

    @Composable
    fun OnboardingOverlay(
        container: AppContainer,
        vm: StationViewModel,
        studioVm: StudioViewModel,
        hasKeys: Boolean,
        spotifyConnected: Boolean,
        onNavigate: (String) -> Unit,
        onDismiss: () -> Unit,
    ) {
        OnboardingWizard(
            hasKeys = hasKeys,
            spotifyConnected = spotifyConnected,
            onStartDemo = {
                container.settingsRepo.update { it.copy(musicSource = "DEMO", onboardingCompleted = true) }
                container.radio.selectMusicSource(MusicSourceType.DEMO)
                onDismiss()
                vm.startStation()
            },
            onOpenVault = {
                onDismiss()
                onNavigate("Settings")
            },
            onBuildStarterAssets = {
                studioVm.buildMissing()
                onDismiss()
                onNavigate("Studio")
            },
            onComplete = {
                container.settingsRepo.update { it.copy(onboardingCompleted = true) }
                onDismiss()
            },
        )
    }
}
