package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationAlert
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.components.AlertBanner
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.theme.CaveFmTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class SystemAndVaultParityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun healthTabAndAlertBannerFireAllCriticalCallbacks() {
        var verified = 0
        var doze = 0
        var appSettings = 0
        var cleared = 0
        var alertFixed: StationAlert? = null
        val repo = SettingsRepository(FakeKeyValueStore())
        val initialSettings = repo.settings.value

        compose.setContent {
            CaveFmTheme {
                androidx.compose.foundation.layout.Column {
                    AlertBanner(
                        alerts = listOf(StationAlert.DiskLow(100), StationAlert.ThermalCritical(46.0f)),
                        onInspect = {},
                        onFix = { alertFixed = it },
                    )
                    TelemetrySettingsScreen(
                        repo = repo,
                        health = {},
                        device = DeviceHealth(batteryPct = 80, batteryTempC = 25f, diskFreeMb = 4000),
                        llm = LatencyStats(),
                        tts = LatencyStats(),
                        dsp = LatencyStats(),
                        spotifyPoll = LatencyStats(),
                        nowEpochMs = 1_750_000_000_000L,
                        slaPercent = 95f,
                        offlineFallbacks = 0,
                        keyMetrics = emptyList(),
                        verifyResults = emptyList(),
                        settings = initialSettings,
                        geminiKeys = emptyList(),
                        spotifyClientId = "",
                        spotifyConnected = false,
                        spotifyUserName = null,
                        spotifyAuthError = null,
                        onVerifyKeys = { verified++ },
                        onAddGeminiKey = {},
                        onRemoveGeminiKey = {},
                        onSaveSpotifyClientId = {},
                        onConnectSpotify = { _, _ -> },
                        onDisconnectSpotify = {},
                        onRequestBatteryExemption = { doze++ },
                        onOpenAppSettings = { appSettings++ },
                        onUpdateSettings = repo::update,
                        onModelsChanged = {},
                        onExport = repo::exportJson,
                        onImport = repo::importJson,
                        onShareDiagnostics = {},
                        onClearCache = { cleared++ },
                    )
                }
            }
        }
        compose.onNodeWithText("Check").performClick()
        assertTrue(alertFixed is StationAlert.ThermalCritical)

        compose.onNodeWithText("Doze").performScrollTo().performClick()
        compose.onNodeWithText("App Battery").performScrollTo().performClick()
        compose.onNodeWithText("Verify Keys Now").performScrollTo().performClick()
        compose.onNodeWithText("Clear Cache").performScrollTo().performClick()
        compose.onNodeWithText("Confirm").performClick()
        assertEquals(1, doze)
        assertEquals(1, appSettings)
        assertEquals(1, verified)
        assertEquals(1, cleared)
    }

    @Test
    fun vaultTabFiresCredentialConnectExportAndDiagnosticsCallbacks() {
        var addedKey: String? = null
        var removedKey: String? = null
        var savedClientId: String? = null
        var connectedApp: Pair<String, Boolean>? = null
        var exported = 0
        var sharedDiag = 0
        val repo = SettingsRepository(FakeKeyValueStore())
        val initialSettings = repo.settings.value

        compose.setContent {
            CaveFmTheme {
                TelemetrySettingsScreen(
                    repo = repo,
                    health = {},
                    device = DeviceHealth(),
                    llm = LatencyStats(),
                    tts = LatencyStats(),
                    dsp = LatencyStats(),
                    spotifyPoll = LatencyStats(),
                    nowEpochMs = 1_750_000_000_000L,
                    slaPercent = 100f,
                    offlineFallbacks = 0,
                    keyMetrics = emptyList(),
                    verifyResults = emptyList(),
                    settings = initialSettings,
                    geminiKeys = listOf("AIzaTestExistingKey1234567890"),
                    spotifyClientId = "client123",
                    spotifyConnected = false,
                    spotifyUserName = null,
                    spotifyAuthError = null,
                    onVerifyKeys = {},
                    onAddGeminiKey = { addedKey = it },
                    onRemoveGeminiKey = { removedKey = it },
                    onSaveSpotifyClientId = { savedClientId = it },
                    onConnectSpotify = { id, app -> connectedApp = id to app },
                    onDisconnectSpotify = {},
                    onRequestBatteryExemption = {},
                    onOpenAppSettings = {},
                    onUpdateSettings = repo::update,
                    onModelsChanged = {},
                    onExport = {
                        exported++
                        repo.exportJson()
                    },
                    onImport = repo::importJson,
                    onShareDiagnostics = { sharedDiag++ },
                    onClearCache = {},
                )
            }
        }
        compose.onNodeWithText("Vault").performClick()
        compose.onNodeWithText("Add Gemini API Key (header-only auth)").performScrollTo().performTextReplacement("AIzaNewTestKey0000000001")
        compose.onNodeWithText("Add Key").performScrollTo().performClick()
        assertEquals("AIzaNewTestKey0000000001", addedKey)

        compose.onNodeWithText("Remove").performScrollTo().performClick()
        compose.onNodeWithText("Confirm").performClick()
        assertEquals("AIzaTestExistingKey1234567890", removedKey)

        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertEquals("client123", savedClientId)
        compose.onNodeWithText("Connect (App)").performScrollTo().performClick()
        assertEquals("client123" to true, connectedApp)
        compose.onNodeWithText("Export Station JSON (zero secrets)").performScrollTo().performClick()
        compose.onNodeWithText("Share Diagnostics").performScrollTo().performClick()
        assertEquals(1, exported)
        assertEquals(1, sharedDiag)
    }
}
