package com.cavefm.radio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.AiProviderRegistry
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.KeySlot
import com.cavefm.brain.LocalLanAiConfig
import com.cavefm.brain.SynthesisBudget
import com.cavefm.brain.TtsAudio
import com.cavefm.brain.TtsGateway
import com.cavefm.brain.VoicePipeline
import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.di.AlertsWiring
import com.cavefm.domain.model.OutputCategory
import com.cavefm.domain.model.StationSettings
import com.cavefm.music.SpotifyAuthManager
import com.cavefm.remote.CouchRemoteServer
import com.cavefm.remote.RemoteCommandResult
import com.cavefm.remote.RemoteStatusSnapshot
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import kotlin.math.abs

/** Deep contract tests for NEW-11, NEW-15, NEW-16, NEW-18, NEW-19, NEW-20. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class DeepContracts42Test {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun new11_new15_new16_exactConflictsGuestSecurityAndOfflineAuth() =
        runTest {
            val shortA = WeeklyShow("A", listOf(5), 22 * 60, 22 * 60 + 10, "Vex")
            val shortB = WeeklyShow("B", listOf(5), 22 * 60 + 5, 23 * 60, "Echo")
            assertEquals(listOf("A" to "B"), WeeklyShowScheduler.conflicts(listOf(shortA, shortB)))

            val db =
                Room
                    .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), CaveFmDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val server =
                CouchRemoteServer(
                    "127.0.0.1",
                    0,
                    FakeClock(),
                    nowPlayingProvider = { RemoteStatusSnapshot("S", "A", "Echo", null, "MONITORING", guestEnabled = true) },
                    commandHandler = { _, _, _ -> RemoteCommandResult(true, "ok") },
                )
            server.start("127.0.0.1")
            try {
                val guestTok = server.issueGuestToken().token
                val voiceConn =
                    (URL("http://127.0.0.1:${server.boundPort}/api/voice").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("X-CaveFM-Token", guestTok)
                        outputStream.use { it.write(ByteArray(32)) }
                    }
                assertEquals("Guest POST /api/voice must be 403 Forbidden", 403, voiceConn.responseCode)

                val expId =
                    db.guestDedicationDao().insert(
                        GuestDedicationEntity(guestToken = guestTok, message = "Late", createdAtEpochMs = 100L, expiresEpochMs = 500L),
                    )
                assertEquals(0, db.guestDedicationDao().claimPending(expId, "Late", false, now = 600L))
            } finally {
                server.stop()
                db.close()
            }

            // NEW-16: SpotifyAuthManager makes ZERO HTTP calls when offlineStrict == true.
            val mockServer = MockWebServer()
            mockServer.start()
            try {
                val sec = SecureStorage(AesGcmSecretCipher(ByteArray(32) { 4 }), FakeKeyValueStore())
                sec.spotifyClientId = "cid"
                sec.spotifyRefreshToken = "rtok"
                val auth =
                    SpotifyAuthManager(
                        OkHttpClient(),
                        sec,
                        FakeClock(),
                        tokenUrl = mockServer.url("/token").toString(),
                        offlineStrict = { true },
                    )
                assertFalse(auth.refresh())
                assertFalse(auth.exchangeCode("code123"))
                assertEquals(0, mockServer.requestCount)
            } finally {
                mockServer.shutdown()
            }
        }

    @Test
    fun new18_new19_new20_profilesLimiterSingleBudgetChargeAndSymbolicReplay() =
        runTest {
            val sProf =
                StationSettings(
                    voiceProfiles = mapOf("HEADPHONES" to 3f, "speaker" to -2f),
                    duckProfiles = mapOf("headphones" to -4f),
                )
            assertTrue(AlertsWiring.voiceGainLinear(sProf, OutputCategory.HEADPHONES) > 1.3f)
            assertTrue(AlertsWiring.voiceGainLinear(sProf, OutputCategory.SPEAKER) < 0.85f)
            assertEquals(1f, AlertsWiring.voiceGainLinear(sProf, OutputCategory.UNKNOWN), 0.001f)
            assertEquals(-22f, AlertsWiring.bedDuckDb(sProf, OutputCategory.HEADPHONES), 0.01f)
            val hotWav =
                File(temp.root, "hot.wav").apply {
                    writeBytes(WavCodec.encode(ShortArray(2400) { i -> if (i % 2 == 0) 32000 else -32000 }, 24000))
                }
            val (limitedPcm, _) = BreakCommitter.decodeAndGainPcm(hotWav.path, 1f)
            assertTrue(limitedPcm.all { it.isFinite() } && limitedPcm.maxOf { abs(it) } <= 0.85f)

            val clock = FakeClock()
            val budget = SynthesisBudget(FakeKeyValueStore(), clock, ZoneId.of("Europe/Athens"), dailyLimit = 40, nightReserve = 30)
            val router = GeminiRouter(listOf(KeySlot("k1", "secret")), listOf("m"), listOf("tts1"), clock)
            var ttsCalls = 0
            val fakeTts =
                object : TtsGateway {
                    override suspend fun synthesize(
                        apiKey: String,
                        model: String,
                        directorNote: String,
                        script: String,
                        voiceName: String,
                        callerVoice: String?,
                    ): TtsAudio {
                        ttsCalls++
                        return TtsAudio(FloatArray(2400) { 0.1f }, 24000)
                    }
                }
            val vp = VoicePipeline(fakeTts, { router }, { AiProviderRegistry(emptyList(), emptyList()) }, clock, budget)
            val factory =
                AssetFactory(
                    temp.newFolder("assets"),
                    fakeTts,
                    { "secret" },
                    { "tts1" },
                    clock,
                    { router },
                    rpmSpacerMs = 0L,
                    budget = budget,
                    voices = vp,
                    lan = { LocalLanAiConfig() },
                )
            factory.buildMissing({ _, _, _ -> }, maxClips = 3)
            assertEquals(3, ttsCalls)
            assertEquals("Budget must charge 1 per clip, not 2", 3, budget.snapshot().batchUsed)

            val dec = BreakDecisionEntity("d_q", null, 1000L, "SPOTIFY", "lost", "MONITORING", null, "rejected", "output_lost")
            val rep = SymbolicIncidentReplayer.replay(dec)
            assertTrue(rep.predictedOutcome.contains("BLOCKED") && !rep.fixtureJson.contains("secret"))
        }
}
