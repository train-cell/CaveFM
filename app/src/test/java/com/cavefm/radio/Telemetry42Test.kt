package com.cavefm.radio

import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.music.SourceProblem
import com.cavefm.music.SourceProblemKind
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.telemetry.DiagnosticsExporter
import com.cavefm.telemetry.OutboundHealthWebhook
import com.cavefm.telemetry.Percentiles
import com.cavefm.telemetry.SourceReadiness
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** FIX-09 (SLA), FIX-10 (p95), FIX-13 (fallback metrics/Grafana), FIX-14 (readiness/webhook), FIX-19/20. */
@OptIn(ExperimentalCoroutinesApi::class)
class Telemetry42Test {
    @Test
    fun fix09_lateButAiredMatchesSessionSlaAndExcludesUnknownDeadline() =
        runTest {
            val clock = FakeClock()
            val music = FakeMusicSource()
            val events = mutableMapOf<String, BreakEvent>()
            val stats = TelemetryCollector(onEvent = { events[it.breakId] = it })
            val queue = FakeShoutoutSource().apply { pending.add(ShoutoutItem(id = 7, sender = "A", message = "Hi")) }
            val director =
                RadioDirector(
                    music,
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                    FakeContextProvider(),
                    object : BreakFactory {
                        override suspend fun produce(request: BreakRequest): BreakArtifact {
                            clock.advanceBy(3_000L)
                            return FakeBreakFactory().produce(request)
                        }
                    },
                    FakeFallbackSource(),
                    queue,
                    FakeBroadcastLogDao(),
                    FakeAudioPlayer(),
                    SettingsRepository(FakeKeyValueStore()),
                    clock,
                    this,
                    telemetry = stats,
                )
            music.track = TestFixtures.track("A", durationMs = 240_000L, progressMs = 239_000L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            music.track = TestFixtures.track("B", progressMs = 2_000L, isPlaying = true)
            director.pollOnce()
            runCurrent()

            assertEquals(-2000L, events.values.single().marginMs)
            val d = DeliveryMetrics.from(events.values.toList())
            assertEquals(0, d.ready)
            assertEquals(1, d.eligible)
            assertEquals(1, d.original)
            assertEquals(0f, stats.snapshot.value.preGenSlaPercent, 0.01f)

            val unknown = BreakEvent("u1", 0, "aired", true, "TRACK_BRIDGE", readyMs = 100, endedMs = 9000, source = "live")
            assertEquals(0, DeliveryMetrics.from(listOf(unknown)).eligible)
        }

    @Test
    fun fix10_nearestRankP95AcrossEdgeSizesAndAutoIsolation() {
        assertNull(Percentiles.p95(emptyList()))
        assertEquals(42L, Percentiles.p95(listOf(42L)))
        assertEquals(20_000L, Percentiles.p95(listOf(1000L, 1000L, 1000L, 1000L, 20_000L)))
        assertEquals(19L, Percentiles.p95((1L..19L).toList()))
        assertEquals(19L, Percentiles.p95((1L..20L).toList()))
        assertEquals(95L, Percentiles.p95((1L..100L).toList()))

        val stats = TelemetryCollector()
        val samples = listOf(1000L, 1000L, 1000L, 1000L, 20_000L)
        samples.forEach { stats.recordTotalPregen(it, automatic = true) }
        stats.recordTotalPregen(99_000L, automatic = false)
        assertEquals(20_000L, stats.pregenBudgetMs())
        val ledger =
            DeliveryMetrics
                .from(
                    samples.mapIndexed {
                        i,
                        v,
                        ->
                        BreakEvent("b$i", 0, "aired", true, "TRACK_BRIDGE", v, v, v + 1, "live", 0)
                    },
                ).totalP95
        assertEquals(stats.pregenBudgetMs(), ledger)
    }

    @Test
    fun fix13_fallbackPreparedAiredCancelledAndGrafanaMatch() =
        runTest {
            val stats = TelemetryCollector()
            val music = FakeMusicSource()
            val producer = FakeBreakFactory().apply { failWith = IllegalStateException("net") }
            val queue = FakeShoutoutSource().apply { pending.add(ShoutoutItem(id = 9, sender = "A", message = "Hi")) }
            val director =
                RadioDirector(
                    music,
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                    FakeContextProvider(),
                    producer,
                    FakeFallbackSource(),
                    queue,
                    FakeBroadcastLogDao(),
                    FakeAudioPlayer(),
                    SettingsRepository(FakeKeyValueStore()),
                    FakeClock(),
                    this,
                    telemetry = stats,
                )
            music.track = TestFixtures.track("A", progressMs = 170_000L, isPlaying = true)
            director.pollOnce()
            runCurrent()
            director.queueChanged()
            runCurrent()

            val snap = stats.snapshot.value
            assertEquals(1, snap.offlineFallbacks)
            assertEquals(0, snap.offlineFallbacksAired)
            assertEquals(1, snap.offlineFallbacksCancelled)
            assertEquals(1, snap.offlineFallbacksCancelledByCause["queue_changed"])

            val prom = DiagnosticsExporter.prometheusText(TelemetrySnapshot(breaksAiredByType = mapOf("STINGER" to 1)))
            val dashboard = File("../deploy/grafana/cavefm-dashboard.json")
            if (dashboard.exists()) {
                val keys = Regex("cavefm_[a-z0-9_]+").findAll(dashboard.readText()).map { it.value }.toSet()
                val emitted =
                    prom
                        .lines()
                        .filter { it.startsWith("cavefm_") }
                        .map { it.substringBefore(" ").substringBefore("{") }
                        .toSet()
                assertTrue("Missing Grafana metrics: ${keys - emitted}", keys.all { it in emitted })
            }
        }

    @Test
    fun fix14_fix19_fix20_readinessWebhookDropsDurationsAndPerSourcePoll() =
        runTest {
            val localOk = SourceReadiness.evaluate(DirectorPhase.MONITORING, MusicSourceType.LOCAL_FOLDER, null, true, false, 1000L, 2000L)
            assertTrue(localOk.sourceReady && localOk.playbackConfirmed)
            val broken =
                SourceReadiness.evaluate(
                    DirectorPhase.MONITORING,
                    MusicSourceType.LOCAL_FOLDER,
                    SourceProblem(SourceProblemKind.PERMISSION, "Revoked", true),
                    false,
                    false,
                    1000L,
                    2000L,
                )
            assertFalse(broken.sourceReady)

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
                            .request(
                                chain.request(),
                            ).code(200)
                            .message("OK")
                            .protocol(Protocol.HTTP_1_1)
                            .body("ok".toResponseBody())
                            .build()
                    }.build()
            val wh = OutboundHealthWebhook(client, FakeClock(), SecretRedactor(), { "https://example.invalid" }, { "tok" })
            wh.tick(true, TelemetrySnapshot(), StationSettings(), emptyList())
            wh.tick(true, TelemetrySnapshot(), StationSettings(), listOf(StationAlert.SpotifyReauthRequired))
            wh.tick(true, TelemetrySnapshot(), StationSettings(), emptyList())
            assertEquals(3, bodies.size)
            assertNotEquals(bodies[0], bodies[1])
            assertTrue(bodies[1].contains("SpotifyReauthRequired"))

            val stats = TelemetryCollector()
            stats.recordQueueDrop("events", 2)
            stats.recordGoodWrite(12_345L)
            stats.recordSourcePoll(MusicSourceType.ICY_STREAM, 35L)
            stats.addDurations(broadcastDeltaMs = 5_000L, playbackDeltaMs = 3_000L)
            val snap = stats.snapshot.value
            assertEquals(2, snap.queueDrops["events"])
            assertEquals(5L, snap.broadcastUptimeSec)
            assertEquals(3L, snap.confirmedPlaybackSec)
            assertEquals(35L, snap.pollBySource["ICY_STREAM"]?.last)
        }
}
