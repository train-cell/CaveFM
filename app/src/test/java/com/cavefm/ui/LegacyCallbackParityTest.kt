package com.cavefm.ui

import android.app.Application
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.AssetCounts
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.screens.FormatClockTuningCard
import com.cavefm.ui.screens.LikedTrackRow
import com.cavefm.ui.screens.OnboardingWizard
import com.cavefm.ui.screens.PlaylistCard
import com.cavefm.ui.screens.StudioScreen
import com.cavefm.ui.screens.TranscriptsScreen
import com.cavefm.ui.theme.CaveFmTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class LegacyCallbackParityTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun legacyStationConfigAll36FieldsRoundTripWithoutOverwritingPreferences() {
        val v1Json =
            """
            {
              "stationName":"Custom Cavern","frequency":"99.9 Pirate","language":"EL","timezone":"Europe/London",
              "edginess":9,"customSystemPrompt":"Keep it sharp","city":"Patras","lat":38.2466,"lon":21.7346,
              "rssFeeds":["https://example.org/rss"],
              "formatClock":{
                "pollIntervalSec":6,"pregenTriggerRatio":0.72,"minTrackDurationSec":90,"stingerEveryNTracks":3,
                "djBreakMinTracks":4,"djBreakMaxTracks":6,"skitEveryNTracks":11,"multiSpeakerEveryNBreaks":5,
                "newsBulletinIntervalMin":90,"maxScriptWords":70,"maxMultiSpeakerWords":100,"minScriptWords":20,"antiRepetitionHistory":15
              },
              "llmModels":["gemini-3.5-flash-lite"],"ttsModels":["gemini-3.8-flash-tts"],
              "audio":{
                "duckMode":"CONCURRENT_DIRECT","defaultFxPreset":"PIRATE_GRITTY","prependStaticSfx":false,
                "voiceGainDb":2.5,"bedDuckDb":-20.0,"cacheMaxFiles":45,"cacheMaxAgeHours":24
              },
              "batteryTempWarnC":41.0,"diskFreeWarnMb":750,"oledBurnInProtection":false,"autoStartOnBoot":true
            }
            """.trimIndent()
        val store = FakeKeyValueStore().apply { putString(SettingsRepository.KEY_SETTINGS, v1Json) }
        val repo = SettingsRepository(store)
        val s = repo.settings.value
        assertEquals("Custom Cavern", s.stationName)
        assertEquals("99.9 Pirate", s.frequency)
        assertEquals(9, s.edginess)
        assertEquals("Keep it sharp", s.customSystemPrompt)
        assertEquals(6, s.formatClock.pollIntervalSec)
        assertEquals(FxPreset.PIRATE_GRITTY, s.audio.defaultFxPreset)
        assertEquals(2.5f, s.audio.voiceGainDb, 0.01f)
        assertTrue(s.autoStartOnBoot)
        val repo2 = SettingsRepository(FakeKeyValueStore())
        assertTrue(repo2.importJson(repo.exportJson()))
        // FIX-11: boot auto-start is a device choice; a file never enables it.
        assertEquals(s.copy(autoStartOnBoot = false), repo2.settings.value)
    }

    @Test
    fun playlistItemCardsFirePlayAssignAndDedicateCallbacks() {
        var assignedPair: Pair<String, String>? = null
        var dedicatedTrack = 0
        val pl = SpotifyPlaylist("p1", "Night Synth", "User", 42, "spotify:playlist:p1", null)
        val dj = DjPersona(id = 1, name = "Echo", startHour = 23, endHour = 7)
        val track = TrackInfo("t1", "Midnight Bus", "Athens Synth", durationMs = 200_000, isPlaying = false)

        compose.setContent {
            CaveFmTheme {
                androidx.compose.foundation.layout.Column {
                    PlaylistCard(pl, listOf(dj), onPlay = {}, onAssign = { p, l -> assignedPair = p.name to l.uri })
                    LikedTrackRow(track, onPlay = {}, onDedicate = { dedicatedTrack++ })
                }
            }
        }
        compose.onNodeWithText("Echo").performClick()
        assertEquals("Echo" to "spotify:playlist:p1", assignedPair)
        compose.onNodeWithText("+Ded").performClick()
        assertEquals(1, dedicatedTrack)
    }

    @Test
    fun studioScreenAndFormatClockFireAllCallbacks() {
        var buildCalls = 0
        var auditioned: String? = null
        compose.setContent {
            CaveFmTheme {
                StudioScreen(
                    personas = DefaultStationBible.defaultPersonas,
                    assetCounts = AssetCounts(3, 5, 2, 3),
                    building = false,
                    buildProgress = null,
                    onBuildMissing = { buildCalls++ },
                    onCancelBuild = {},
                    onRegenerate = {},
                    onPreviewScript = {},
                    onAudition = { auditioned = it.name },
                    onSavePersona = {},
                    onDeletePersona = {},
                    auditionResult = null,
                )
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Build Missing"))
        compose.onNodeWithText("Build Missing").assertIsEnabled().performClick()
        assertEquals(1, buildCalls)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Test Voice"))
        compose.onAllNodesWithText("Test Voice").onFirst().performClick()
        assertEquals("Static", auditioned)
    }

    @Test
    fun formatClockTuningAppliesModelChangesOnceOnConfirm() {
        var modelsChanged = 0
        var updated = 0
        compose.setContent {
            CaveFmTheme {
                androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
                    FormatClockTuningCard(
                        settings = StationSettings(),
                        onUpdateSettings = { updated++ },
                        onModelsChanged = { modelsChanged++ },
                    )
                }
            }
        }
        compose
            .onNodeWithText("LLM Model Cascade (one per line)")
            .performScrollTo()
            .performTextReplacement("gemini-3.5-flash-lite\ngemma-4-31b-it")
        assertEquals(0, modelsChanged)
        compose.onNodeWithText("Apply model changes").performScrollTo().performClick()
        assertEquals(1, modelsChanged)
        assertEquals(1, updated)
    }

    @Test
    fun transcriptsScreenFiresBookmarkAndPreviewConfirmedShareLogs() {
        val wavFile = temp.newFile("sample.wav").apply { writeBytes(WavCodec.encode(ShortArray(2400) { 1000 }, 24_000)) }
        var bookmarkedId: Long? = null
        var sharedLogs = 0
        val entry =
            BroadcastLogEntity(
                id = 42,
                createdAtEpochMs = 1_750_000_000_000L,
                shiftId = "echo",
                personaName = "Echo",
                segmentType = "TRACK_BRIDGE",
                prevTrack = "A",
                nextTrack = "B",
                transcript = "Late night line from Athens",
                avoidSummary = null,
                llmModel = "gemini-3.5-flash-lite",
                llmKeyId = "kf_1",
                ttsModel = "gemini-3.8-flash-tts",
                ttsKeyId = "kf_1",
                llmMs = 1000,
                ttsMs = 2000,
                dspMs = 30,
                durationSec = 5.0f,
                audioFilePath = wavFile.path,
            )

        compose.setContent {
            CaveFmTheme {
                TranscriptsScreen(
                    entries = listOf(entry),
                    debugLogs = listOf("[23:42:00][I] Station ready", "[23:42:01][E] Timeout"),
                    onReplay = {},
                    onShareLogs = { sharedLogs++ },
                    onBookmark = { bookmarkedId = it.id },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("☆ Save").performClick()
        assertEquals(42L, bookmarkedId)
        compose.onNodeWithText("Share Logs").performClick()
        assertEquals(0, sharedLogs)
        compose.onNodeWithText("Share").performClick()
        assertEquals(1, sharedLogs)
        compose.onNodeWithText("Debug Logs").performClick()
        compose.onNodeWithText("E").performClick()
    }

    @Test
    fun onboardingWizardFiresDemoAndNavigationCallbacks() {
        var demoStarted = 0
        var completed = 0
        compose.setContent {
            CaveFmTheme {
                OnboardingWizard(
                    hasKeys = false,
                    spotifyConnected = false,
                    onStartDemo = { demoStarted++ },
                    onOpenVault = {},
                    onBuildStarterAssets = {},
                    onComplete = { completed++ },
                )
            }
        }
        compose.onNodeWithText("Next").performClick()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Try 60s Offline Demo").performClick()
        assertEquals(1, demoStarted)
        assertEquals(1, completed)
    }
}
