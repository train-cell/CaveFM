package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.AssetCounts
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.screens.StudioScreen
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.screens.TranscriptsScreen
import com.cavefm.ui.theme.CaveFmTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Studio, Logs and System parity: build cancel, persona CRUD, asset preview, replay, vault and tuning. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class StudioLogsSystemParityTest {
    @get:Rule val compose = createComposeRule()

    private val echo = DefaultStationBible.defaultPersonas.first { it.name == "Echo" }.copy(id = 5, isDefault = false)

    @Test
    fun studioCancelBuildAndPersonaCrudFire() {
        var cancelled = 0
        var saved: String? = null
        var deleted: String? = null
        compose.setContent {
            CaveFmTheme {
                StudioScreen(
                    personas = listOf(echo),
                    assetCounts = AssetCounts(3, 5, 2, 3),
                    building = true,
                    buildProgress = "Building stingers…" to 0.5f,
                    onBuildMissing = {},
                    onCancelBuild = { cancelled++ },
                    onRegenerate = {},
                    onPreviewScript = {},
                    onAudition = {},
                    onSavePersona = { saved = it.name },
                    onDeletePersona = { deleted = it.name },
                    auditionResult = null,
                )
            }
        }
        compose.onNodeWithText("Cancel").press()
        assertEquals(1, cancelled)

        compose.onNodeWithText("Edit").press()
        compose.onNodeWithText("Save").press()
        compose.onNodeWithText("Save anyway").press()
        compose.waitForIdle()
        assertEquals("Echo", saved)

        compose.onNodeWithText("Edit").press()
        compose.onNodeWithText("Delete").press()
        compose.onNodeWithText("Delete Echo?").assertExists()
        compose.onAllNodesWithText("Delete").onLast().press()
        assertEquals("Echo", deleted)
    }

    @Test
    fun studioAssetPreviewAndRegenerateFire() {
        var previewed: String? = null
        var regenerated: String? = null
        compose.setContent {
            CaveFmTheme {
                StudioScreen(
                    personas = listOf(echo),
                    assetCounts = AssetCounts(3, 5, 2, 3),
                    building = false,
                    buildProgress = null,
                    onBuildMissing = {},
                    onCancelBuild = {},
                    onRegenerate = { regenerated = it.title },
                    onPreviewScript = { previewed = it.title },
                    onAudition = {},
                    onSavePersona = {},
                    onDeletePersona = {},
                    auditionResult = null,
                )
            }
        }
        compose.onNodeWithText("Browse Assets").press()
        compose.onAllNodesWithText("Play").onFirst().press()
        compose.onAllNodesWithText("Regen").onFirst().press()
        assertTrue(previewed != null)
        assertTrue(regenerated != null)
    }

    @Test
    fun transcriptsReplayFiresForExistingWav() {
        val wav =
            java.io.File.createTempFile("replay", ".wav").apply {
                writeBytes(WavCodec.encode(ShortArray(2400) { 1000 }, 24_000))
                deleteOnExit()
            }
        var replayed: Long? = null
        val entry =
            BroadcastLogEntity(
                id = 77,
                createdAtEpochMs = 1_750_000_000_000L,
                shiftId = "echo",
                personaName = "Echo",
                segmentType = "TRACK_BRIDGE",
                prevTrack = "A",
                nextTrack = "B",
                transcript = "Late night line",
                avoidSummary = null,
                llmModel = "m",
                llmKeyId = "k",
                ttsModel = "t",
                ttsKeyId = "k",
                llmMs = 1,
                ttsMs = 2,
                dspMs = 3,
                durationSec = 5f,
                audioFilePath = wav.path,
            )
        compose.setContent {
            CaveFmTheme {
                TranscriptsScreen(entries = listOf(entry), onReplay = { replayed = it.id })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Replay Audio").press()
        assertEquals(77L, replayed)
    }

    @Test
    fun vaultDisconnectImportAndTuningUpdateFireWithCorrectArguments() {
        var disconnected = 0
        var imported = 0
        var modelsChanged = 0
        var updated = 0
        val repo = SettingsRepository(FakeKeyValueStore())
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
                    nowEpochMs = 0L,
                    slaPercent = 0f,
                    offlineFallbacks = 0,
                    keyMetrics = emptyList<KeyModelMetrics>(),
                    verifyResults = emptyList<KeyVerifyResult>(),
                    settings = StationSettings(),
                    geminiKeys = emptyList(),
                    spotifyClientId = "client123",
                    spotifyConnected = true,
                    spotifyUserName = null,
                    spotifyAuthError = null,
                    onVerifyKeys = {},
                    onAddGeminiKey = {},
                    onRemoveGeminiKey = {},
                    onSaveSpotifyClientId = {},
                    onConnectSpotify = { _, _ -> },
                    onDisconnectSpotify = { disconnected++ },
                    onRequestBatteryExemption = {},
                    onOpenAppSettings = {},
                    onUpdateSettings = { updated++ },
                    onModelsChanged = { modelsChanged++ },
                    onExport = { repo.exportJson() },
                    onImport = {
                        imported++
                        repo.importJson(it)
                    },
                    onShareDiagnostics = {},
                    onClearCache = {},
                )
            }
        }
        compose.onNodeWithText("Vault").press()
        compose.onNodeWithText("Disconnect").press()
        compose.onNodeWithText("Confirm").press()
        assertEquals(1, disconnected)

        compose.onNodeWithText("Paste station JSON").performScrollTo().performTextReplacement("""{"stationName":"Imported"}""")
        compose.onNodeWithText("Import").press()
        compose.onNodeWithText("Review station changes").assertExists()
        compose.onNodeWithText("Apply").press()
        assertEquals(1, imported)
        assertEquals(1, modelsChanged)
        assertEquals("Imported", repo.settings.value.stationName)

        // Invalid JSON never opens the review dialog.
        compose.onNodeWithText("Paste station JSON").performScrollTo().performTextReplacement("not json")
        compose.onNodeWithText("Import").press()
        compose.onNodeWithText("Invalid JSON").assertExists()

        compose.onNodeWithText("Tuning").press()
        compose.onNodeWithText("Station name").performScrollTo().performTextReplacement("Renamed")
        assertTrue(updated > 0)
    }
}
