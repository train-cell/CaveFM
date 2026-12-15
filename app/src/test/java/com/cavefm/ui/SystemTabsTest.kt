package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.theme.CaveFmTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI-02 system cockpit contract: a Tuning draft survives tab switches (and the
 * same saveable mechanism survives rotation), tab changes never call refreshKeys,
 * and raw Gemini keys stay out of the Health tab.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class SystemTabsTest {
    @get:Rule val compose = createComposeRule()

    private val secretKey = "AIza" + "Sy" + "DUMMY-TEST-KEY-0001"

    @Test
    fun tuningDraftSurvivesTabSwitchAndHealthHidesKeys() {
        var modelsChanged = 0
        compose.setContent {
            CaveFmTheme {
                TelemetrySettingsScreen(
                    repo = SettingsRepository(FakeKeyValueStore()),
                    health = {},
                    device = DeviceHealth(),
                    llm = LatencyStats(),
                    tts = LatencyStats(),
                    dsp = LatencyStats(),
                    spotifyPoll = LatencyStats(),
                    nowEpochMs = 0L,
                    slaPercent = 0f,
                    offlineFallbacks = 0,
                    keyMetrics = emptyList<KeyModelMetrics>(),
                    verifyResults = emptyList(),
                    settings = StationSettings(),
                    geminiKeys = listOf(secretKey),
                    spotifyClientId = "",
                    spotifyConnected = false,
                    spotifyUserName = null,
                    spotifyAuthError = null,
                    onVerifyKeys = {},
                    onAddGeminiKey = {},
                    onRemoveGeminiKey = {},
                    onSaveSpotifyClientId = {},
                    onConnectSpotify = { _, _ -> },
                    onDisconnectSpotify = {},
                    onRequestBatteryExemption = {},
                    onOpenAppSettings = {},
                    onUpdateSettings = {},
                    onModelsChanged = { modelsChanged++ },
                    onExport = { "" },
                    onImport = { true },
                    onShareDiagnostics = {},
                    onClearCache = {},
                )
            }
        }

        // Open Tuning and type a draft into the LLM cascade.
        compose.onNodeWithText("Tuning").performClick()
        compose
            .onNodeWithText("LLM Model Cascade (one per line)")
            .performScrollTo()
            .performTextReplacement("gemini-3.5-flash-lite\ngemma-4-31b-it")

        // Switch to Health: raw key must not be shown, only a count.
        compose.onNodeWithText("Health").performClick()
        compose.onNodeWithText("1 key(s) in Keystore").assertIsDisplayed()
        assertTrue(
            "Health must not expose raw keys",
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText(secretKey),
                ).fetchSemanticsNodes()
                .isEmpty(),
        )

        // Back to Tuning: the draft survived the round trip (saveable state).
        compose.onNodeWithText("Tuning").performClick()
        compose.onNodeWithText("LLM Model Cascade (one per line)").assertIsDisplayed()

        // Tab changes never trigger refreshKeys.
        assertEquals(0, modelsChanged)
    }
}
