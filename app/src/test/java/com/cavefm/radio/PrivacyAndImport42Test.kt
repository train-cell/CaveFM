package com.cavefm.radio

import com.cavefm.brain.AiProviderRegistry
import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.LocalLanAiConfig
import com.cavefm.brain.PromptBuilder
import com.cavefm.brain.SynthesisPurpose
import com.cavefm.brain.TtsPrompt
import com.cavefm.brain.VoicePipeline
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.MetadataPrivacyGate
import com.cavefm.music.SpotifyLibrary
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
import com.cavefm.ui.viewmodel.PlaylistsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIX-02 (P0 metadata privacy), FIX-11 (partial import), FIX-12 (shared preset). */
@OptIn(ExperimentalCoroutinesApi::class)
class PrivacyAndImport42Test {
    @Test
    fun fix02_autoDedicationAndDerivedFieldsNeverLeakWhenSharingOff() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val clock = FakeClock()
                val music = FakeMusicSource()
                val queue = FakeShoutoutSource()
                val log = FakeBroadcastLogDao()
                val audio = FakeAudioPlayer()
                val cfg = SettingsRepository(FakeKeyValueStore()).apply { update { it.copy(allowSourceMetadataToAi = false) } }
                var capturedPrompt = ""
                val director =
                    RadioDirector(
                        music,
                        object : PersonaSource {
                            override suspend fun all() = listOf(TestFixtures.persona())
                        },
                        FakeContextProvider(),
                        object : BreakFactory {
                            override suspend fun produce(request: BreakRequest): BreakArtifact {
                                capturedPrompt = PromptBuilder().userContext(request.context, 65)
                                return FakeBreakFactory().produce(request)
                            }
                        },
                        FakeFallbackSource(),
                        queue,
                        log,
                        audio,
                        cfg,
                        clock,
                        this,
                    )
                val vm =
                    PlaylistsViewModel(
                        object : SpotifyLibrary {
                            override val lastError: String? = null

                            override suspend fun playlists() = emptyList<SpotifyPlaylist>()

                            override suspend fun likedTracks(limit: Int) = emptyList<TrackInfo>()

                            override suspend fun searchChecked(query: String) = emptyList<TrackInfo>()

                            override suspend fun queue(uri: String) = true
                        },
                        queue,
                        clock,
                        allowMetadata = { cfg.settings.value.allowSourceMetadataToAi },
                    )
                val future = TestFixtures.track("B", name = "MARKER_46", artist = "ARTIST_87")
                vm.dedicate(future)
                runCurrent()
                assertTrue(queue.pending.single().isAutoDedication)
                assertEquals("spotify:track:B", queue.pending.single().requestedTrackUri)

                music.queued = future
                music.track = TestFixtures.track("A", name = "PREV_MARKER_11", artist = "PREV_ART_22", progressMs = 170_000)
                director.pollOnce()
                runCurrent()
                assertTrue(capturedPrompt.isNotBlank())
                listOf("MARKER_46", "ARTIST_87", "PREV_MARKER_11", "PREV_ART_22").forEach { m ->
                    assertFalse("Leaked $m in $capturedPrompt", capturedPrompt.contains(m))
                }
                music.track = future.copy(progressMs = 1000L, isPlaying = true)
                director.pollOnce()
                runCurrent()
                assertEquals(1, audio.plays.size)
                assertNull(log.inserted.single().nextTrack)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun fix02_sanitizeContextMidFlightRevocationAndSeparateExplicitText() =
        runTest {
            assertFalse(MetadataPrivacyGate.effectiveAllows(true, SourceCapabilities(allowsAiMetadata = false)))
            assertFalse(MetadataPrivacyGate.effectiveAllows(false, SourceCapabilities(allowsAiMetadata = true)))
            val raw =
                BroadcastContext(
                    segment = SegmentType.TRACK_BRIDGE,
                    shiftId = "night",
                    djName = "Echo",
                    timeLabel = "23:42",
                    weather = "Clear",
                    prevTrack = "PREV_99 - PA_99",
                    nextTrack = "NEXT_88 - NA_88",
                    news = null,
                    shoutout = "Next up by request: MARKER_46 — ARTIST_87",
                    avoidHistory = listOf(AvoidEntry("22:00", "HIST_MARKER_77", "bridge")),
                    avoidMotifs = listOf("MOTIF_MARKER_66"),
                    behaviorHint = "HINT_MARKER_55",
                    handoverNote = "NOTE_MARKER_44",
                )
            val clean = MetadataPrivacyGate.sanitizeContext(raw, allows = false)
            assertNull(clean.prevTrack)
            assertNull(clean.nextTrack)
            assertEquals(MetadataPrivacyGate.NEUTRAL_DEDICATION, clean.shoutout)
            assertTrue(clean.avoidHistory.isEmpty() && clean.avoidMotifs.isEmpty())
            assertNull(clean.behaviorHint)
            assertNull(clean.handoverNote)

            val explicit =
                ShoutoutItem(id = 1, sender = "Nikos", message = "Χρόνια πολλά!", isAutoDedication = false, allowAiProvider = true)
            assertEquals("Nikos: Χρόνια πολλά!", MetadataPrivacyGate.shoutoutForAi(explicit, allows = false))
            assertNull(MetadataPrivacyGate.shoutoutForAi(explicit.copy(allowAiProvider = false), allows = false))

            val pipeline =
                VoicePipeline(
                    cloud = GeminiTtsClient(OkHttpClient()),
                    currentRouter = { GeminiRouter(emptyList(), emptyList(), emptyList(), FakeClock()) },
                    local = { AiProviderRegistry(emptyList(), emptyList()) },
                    clock = FakeClock(),
                )
            val ex =
                runCatching {
                    pipeline.render(LocalLanAiConfig(), TtsPrompt("n", "Hi", "Charon"), SynthesisPurpose.LIVE, privacyGuard = { false })
                }.exceptionOrNull()
            assertEquals("privacy_revoked", ex?.message)
        }

    @Test
    fun fix11_and_fix12_partialImportProtectionAndSharedPresetAllowlist() {
        val repo = SettingsRepository(FakeKeyValueStore())
        repo.update {
            it.copy(
                stationName = "CaveFM Preset",
                edginess = 9,
                allowSourceMetadataToAi = false,
                musicSource = "LOCAL_FOLDER",
                couchRemoteEnabled = true,
                offlineStrict = true,
                producerView = true,
                icyStreamUrl = "https://radio.example/live?ticket=SYNTHETIC_SECRET",
                city = "SecretTown",
                lat = 37.9838,
                lon = 23.7275,
                customSystemPrompt = "PRIVATE_PROMPT_MARKER",
                houseLore = listOf("PRIVATE_LORE_MARKER"),
                favoriteSources = listOf(FavoriteSource("MyUSB", "LOCAL_FOLDER", "content://usb/secret")),
                weeklyShows = listOf(WeeklyShow("Secret Show", listOf(5), 1320, 60, "Echo")),
                voiceProfiles = mapOf("HEADPHONES" to 2.5f),
                localLanAi = it.localLanAi.copy(enabled = true, baseUrl = "https://lab.internal:8000"),
            )
        }
        val shared = repo.exportPresetJson()
        assertTrue(shared.contains("CaveFM Preset"))
        listOf(
            "SYNTHETIC_SECRET",
            "37.9838",
            "SecretTown",
            "lab.internal",
            "PRIVATE_PROMPT_MARKER",
            "PRIVATE_LORE_MARKER",
            "MyUSB",
            "Secret Show",
            "HEADPHONES",
            "allowSourceMetadataToAi",
        ).forEach { forbidden -> assertFalse("Preset leaked $forbidden", shared.contains(forbidden)) }
        assertTrue(repo.exportJson().contains("PRIVATE_PROMPT_MARKER"))

        val hostile =
            """{"stationName":"SafeName","allowSourceMetadataToAi":true,"musicSource":"SPOTIFY","offlineStrict":false,"webhookEnabled":true}"""
        assertTrue(repo.importJson(hostile))
        val cur = repo.settings.value
        assertEquals("SafeName", cur.stationName)
        assertFalse(cur.allowSourceMetadataToAi)
        assertEquals("LOCAL_FOLDER", cur.musicSource)
        assertTrue(cur.offlineStrict && cur.couchRemoteEnabled && cur.producerView)
        assertFalse(cur.webhookEnabled)
    }
}
