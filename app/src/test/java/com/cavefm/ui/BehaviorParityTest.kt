package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.PlaybackCommand
import com.cavefm.radio.PersonaSource
import com.cavefm.radio.RadioDirector
import com.cavefm.radio.pollOnce
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeBreakFactory
import com.cavefm.testutil.FakeBroadcastLogDao
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeContextProvider
import com.cavefm.testutil.FakeFallbackSource
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.FakeMusicSource
import com.cavefm.testutil.FakeShoutoutSource
import com.cavefm.testutil.TestFixtures
import com.cavefm.ui.components.MeterBars
import com.cavefm.ui.screens.BroadcasterEditorDialog
import com.cavefm.ui.screens.ClassicAir
import com.cavefm.ui.screens.MusicControls
import com.cavefm.ui.screens.StudioDeck
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.screens.TranscriptsScreen
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Behavior parity: meter, Browser, About, pre-gen %, voice/FX, badge, filters. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class BehaviorParityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun musicButtonsControlTracksAndRespectLostOutput() {
        val sent = mutableListOf<PlaybackCommand>()
        val state =
            androidx.compose.runtime.mutableStateOf(
                StationUiState(
                    phase = DirectorPhase.MONITORING,
                    currentTrack = TrackInfo("id", "track", "artist", isPlaying = true, shuffle = false, repeatMode = "off"),
                ),
            )
        compose.setContent { CaveFmTheme { MusicControls(state.value, "SPOTIFY") { sent += it } } }
        listOf("Previous track", "Pause music", "Next track", "Shuffle", "Repeat").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed().performClick()
        }
        assertEquals(
            listOf(
                PlaybackCommand.PREVIOUS,
                PlaybackCommand.PAUSE,
                PlaybackCommand.NEXT,
                PlaybackCommand.SHUFFLE_ON,
                PlaybackCommand.REPEAT_ALL,
            ),
            sent,
        )
        compose.runOnIdle { state.value = state.value.copy(outputLost = true) }
        compose.onNodeWithContentDescription("Next track").assertIsNotEnabled()
    }

    private class Harness {
        val music = FakeMusicSource()
        val shoutouts = FakeShoutoutSource()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val director =
            RadioDirector(
                music = music,
                personas =
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona("Echo", 23, 7))
                    },
                context = FakeContextProvider(),
                breaks = FakeBreakFactory(),
                fallbacks = FakeFallbackSource(),
                shoutouts = shoutouts,
                logDao = FakeBroadcastLogDao(),
                player = FakeAudioPlayer(),
                settingsRepo = SettingsRepository(FakeKeyValueStore()),
                clock = FakeClock(),
                scope = scope,
            )
        val vm =
            StationViewModel(
                director = director,
                settingsRepo = SettingsRepository(FakeKeyValueStore()),
                shoutouts = shoutouts,
                clock = FakeClock(),
                scope = scope,
            )
    }

    private fun renderTelemetry(
        repo: SettingsRepository,
        onConnect: (String, Boolean) -> Unit = { _, _ -> },
    ) {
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
                    keyMetrics = emptyList(),
                    verifyResults = emptyList(),
                    settings = StationSettings(),
                    geminiKeys = emptyList(),
                    spotifyClientId = "client123",
                    spotifyConnected = false,
                    spotifyUserName = null,
                    spotifyAuthError = null,
                    onVerifyKeys = {},
                    onAddGeminiKey = {},
                    onRemoveGeminiKey = {},
                    onSaveSpotifyClientId = {},
                    onConnectSpotify = onConnect,
                    onDisconnectSpotify = {},
                    onRequestBatteryExemption = {},
                    onOpenAppSettings = {},
                    onUpdateSettings = {},
                    onModelsChanged = {},
                    onExport = { repo.exportJson() },
                    onImport = { repo.importJson(it) },
                    onShareDiagnostics = {},
                    onClearCache = {},
                )
            }
        }
    }

    @Test
    fun meterDescribesMusicWithoutInventingAPercentage() {
        compose.setContent {
            CaveFmTheme {
                androidx.compose.foundation.layout.Column {
                    MeterBars(level = 0f, isMusicPlaying = true, isOnAir = false)
                    MeterBars(level = 0.4f, isOnAir = true, isMusicPlaying = false)
                }
            }
        }
        compose.onNodeWithContentDescription("Music playing").assertExists()
        compose.onNodeWithContentDescription("Voice RMS 40%").assertExists()
    }

    @Test
    fun browserConnectFiresWithPreferAppFalse() {
        var connected: Pair<String, Boolean>? = null
        renderTelemetry(SettingsRepository(FakeKeyValueStore())) { id, app -> connected = id to app }
        compose.onNodeWithText("Vault").press()
        compose.onNodeWithText("Browser").performScrollTo().press()
        assertEquals("client123" to false, connected)
    }

    @Test
    fun aboutDialogOpensAndCloses() {
        renderTelemetry(SettingsRepository(FakeKeyValueStore()))
        compose.onNodeWithText("Vault").press()
        compose.onNodeWithText("About & Open-Source Disclaimers").performScrollTo().press()
        compose.onNodeWithText("About CaveFM 108.8").assertExists()
        compose.onNodeWithText("Close").press()
    }

    @Test
    fun voiceAndFxChipsFeedTheSavedPersona() {
        var saved: DjPersona? = null
        compose.setContent {
            CaveFmTheme {
                BroadcasterEditorDialog(
                    initial = null,
                    personas = emptyList(),
                    onAudition = {},
                    auditioning = false,
                    auditionResult = null,
                    onDismiss = {},
                    onSave = { saved = it },
                )
            }
        }
        compose.onNodeWithText("DJ Name").performScrollTo().performTextReplacement("Nova")
        compose.onNodeWithText("Fenrir (Gritty Restless Pirate)").performScrollTo().press()
        compose.onNodeWithText("PIRATE GRITTY").performScrollTo().press()
        compose.onNodeWithText("Save").press()
        compose.onNodeWithText("Save anyway").press()
        compose.waitForIdle()
        assertEquals("Fenrir", saved?.voiceName)
        assertEquals(FxPreset.PIRATE_GRITTY, saved?.fxPreset)
    }

    @Test
    fun shoutoutPadShowsPendingDedicationCount() {
        val h = Harness()
        compose.setContent {
            CaveFmTheme {
                StudioDeck(vm = h.vm, state = StationUiState(phase = DirectorPhase.MONITORING), pendingShoutouts = 2)
            }
        }
        compose.onNodeWithText("Shoutout  ·  2").assertIsDisplayed()
    }

    @Test
    fun segmentFiltersNarrowTheTranscriptList() {
        fun entry(
            id: Long,
            seg: String,
        ) = BroadcastLogEntity(
            id = id,
            createdAtEpochMs = 1_750_000_000_000L,
            shiftId = "echo",
            personaName = "Echo",
            segmentType = seg,
            prevTrack = null,
            nextTrack = null,
            transcript = "line-$id",
            avoidSummary = null,
            llmModel = "m",
            llmKeyId = "k",
            ttsModel = "t",
            ttsKeyId = "k",
            llmMs = 1,
            ttsMs = 2,
            dspMs = 3,
            durationSec = 4f,
            audioFilePath = null,
        )
        compose.setContent {
            CaveFmTheme {
                TranscriptsScreen(entries = listOf(entry(1, "TRACK_BRIDGE"), entry(2, "LISTENER_SHOUTOUT")), onReplay = {})
            }
        }
        compose.onNodeWithText("Live").press()
        compose.onNodeWithText("line-1").assertExists()
        assertTrue(compose.onAllNodesWithText("line-2").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Shoutout").press()
        compose.onNodeWithText("line-2").assertExists()
        assertTrue(compose.onAllNodesWithText("line-1").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun classicAirShowsThePregenPercentageMarker() {
        val h = Harness()
        h.music.track = TestFixtures.track(id = "t1", durationMs = 240_000, isPlaying = true)
        runBlocking { h.director.pollOnce() }
        compose.setContent {
            CaveFmTheme {
                ClassicAir(
                    vm = h.vm,
                    rmsLevel = MutableSharedFlow(),
                    personas = listOf(TestFixtures.persona("Echo", 23, 7)),
                    stationLabel = "Cave FM 108.8",
                    pregenTriggerRatio = 0.65f,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("PRE-GEN 65%").assertExists()
    }
}
