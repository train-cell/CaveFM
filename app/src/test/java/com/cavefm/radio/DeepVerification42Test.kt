package com.cavefm.radio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.music.MediaSessionTrackSensor
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.telemetry.OutboundHealthWebhook
import com.cavefm.telemetry.ReadinessStatus
import com.cavefm.telemetry.StationReadiness
import com.cavefm.telemetry.TelemetryCollector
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Deep regression verification covering privacy, telemetry, webhook, schedule, sensor & history. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class DeepVerification42Test {
    private fun inMemoryDb(): CaveFmDatabase =
        Room
            .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), CaveFmDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    @Test
    fun fix02_fix12_freshInstallPrivacyOffAndPrivateBackupStripsSecrets() {
        val repo = SettingsRepository(FakeKeyValueStore())
        assertFalse("Fresh install must default metadata sharing OFF", repo.settings.value.allowSourceMetadataToAi)
        repo.update {
            it.copy(
                icyStreamUrl = "https://user:pass@radio.example/stream?ticket=SECRET_99",
                localLanAi = it.localLanAi.copy(baseUrl = "https://tok:sec@lab.local:8000/v1?key=ABC"),
                favoriteSources = listOf(FavoriteSource("USB", "LOCAL_FOLDER", "content://com.android.externalstorage/tree/usb")),
            )
        }
        val backup = repo.exportJson()
        listOf("SECRET_99", "user:pass", "tok:sec", "key=ABC", "content://").forEach { secret ->
            assertFalse("Private backup leaked $secret: $backup", backup.contains(secret))
        }
        assertTrue(backup.contains("https://radio.example/stream"))
        assertEquals(
            listOf("allowSourceMetadataToAi", "musicSource"),
            repo.skippedLocalFields("""{"musicSource":"SPOTIFY","allowSourceMetadataToAi":true}"""),
        )
    }

    @Test
    fun fix09_fix14_cancelledArmedNeverSkewsSlaAndWebhookReactsToReadiness() =
        runTest {
            val stats = TelemetryCollector()
            val armed = BreakEvent("b1", 1000L, "armed", true, "TRACK_BRIDGE", readyMs = 2000L, marginMs = 5000L, source = "live")
            stats.recordAttempt(armed)
            stats.recordAttempt(armed.copy(status = "queue_changed", endedMs = 3000L, reason = "queue_changed"))
            assertTrue(
                "Cancelled armed break must leave SLA unknown (NaN)",
                stats.snapshot.value.preGenSlaPercent
                    .isNaN(),
            )
            assertEquals(0, stats.snapshot.value.pregenHits)
            assertEquals(0, DeliveryMetrics.from(listOf(armed.copy(status = "queue_changed", endedMs = 3000L))).eligible)

            var curReadiness = StationReadiness(ReadinessStatus.READY, true, MusicSourceType.LOCAL_FOLDER, true, true, null, 100L, false)
            val bodies = mutableListOf<String>()
            val client =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val buf = okio.Buffer()
                        chain.request().body!!.writeTo(buf)
                        bodies.add(buf.readUtf8())
                        Response
                            .Builder()
                            .request(chain.request())
                            .code(200)
                            .message("OK")
                            .protocol(Protocol.HTTP_1_1)
                            .body("ok".toResponseBody())
                            .build()
                    }.build()
            val wh =
                OutboundHealthWebhook(
                    client,
                    FakeClock(),
                    SecretRedactor(),
                    { "https://example.invalid" },
                    { "tok" },
                    readinessProvider = { curReadiness },
                )
            wh.tick(true, TelemetrySnapshot(), StationSettings(), emptyList())
            curReadiness =
                curReadiness.copy(
                    status = ReadinessStatus.DEGRADED,
                    sourceReady = false,
                    playbackConfirmed = false,
                    cause = "folder_unavailable",
                )
            wh.tick(true, TelemetrySnapshot(), StationSettings(), emptyList())
            curReadiness = curReadiness.copy(status = ReadinessStatus.READY, sourceReady = true, playbackConfirmed = true, cause = null)
            wh.tick(true, TelemetrySnapshot(), StationSettings(), emptyList())
            assertEquals(3, bodies.size)
            assertTrue(bodies[1].contains("\"transition\": \"alert\"") && bodies[1].contains("folder_unavailable"))
            assertTrue(bodies[2].contains("\"transition\": \"recovered\""))
        }

    @Test
    fun new05_new09_new10_nextFullTrackSelfExclusionAndFirstTrackHistory() =
        runTest {
            val sched = BroadcastScheduleController(FakeKeyValueStore(), FakeClock(), ZoneId.of("Europe/Athens"))
            sched.startMusicOnlyTracks(3, startFromNextFullTrack = true)
            assertFalse("Partial current track finish should start counting from next full track", sched.consumeTrackFinished())
            assertEquals(3, sched.musicOnlyTracksState.value)
            assertTrue(sched.consumeTrackFinished())
            assertEquals(2, sched.musicOnlyTracksState.value)

            val sensor = MediaSessionTrackSensor({ true })
            assertFalse(sensor.onMediaControllerMetadata(TestFixtures.track("self1"), packageName = MediaSessionTrackSensor.SELF_PACKAGE))
            assertTrue(sensor.onMediaControllerMetadata(TestFixtures.track("ext1"), packageName = "com.other.player"))

            val db = inMemoryDb()
            try {
                val clock = FakeClock()
                val music = FakeMusicSource()
                val cfg = SettingsRepository(FakeKeyValueStore()).apply { update { it.copy(listeningHistoryEnabled = true) } }
                val director =
                    RadioDirector(
                        music,
                        object : PersonaSource {
                            override suspend fun all() = listOf(TestFixtures.persona())
                        },
                        FakeContextProvider(),
                        FakeBreakFactory(),
                        FakeFallbackSource(),
                        FakeShoutoutSource(),
                        FakeBroadcastLogDao(),
                        FakeAudioPlayer(),
                        cfg,
                        clock,
                        this,
                        history = db.listeningHistoryDao(),
                    )
                music.track = TestFixtures.track("A", progressMs = 10_000L, isPlaying = true)
                repeat(10) {
                    director.pollOnce()
                    runCurrent()
                }
                assertEquals(
                    "10 polls of first song produce exactly 1 history row",
                    1,
                    db
                        .listeningHistoryDao()
                        .observeAll()
                        .first()
                        .size,
                )
                music.track = TestFixtures.track("B", progressMs = 10_000L, isPlaying = true)
                director.pollOnce()
                runCurrent()
                music.track = TestFixtures.track("A", progressMs = 10_000L, isPlaying = true)
                director.pollOnce()
                runCurrent()
                assertEquals(
                    3,
                    db
                        .listeningHistoryDao()
                        .observeAll()
                        .first()
                        .size,
                )
            } finally {
                db.close()
            }
        }
}
