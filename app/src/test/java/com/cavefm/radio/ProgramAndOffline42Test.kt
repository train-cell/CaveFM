package com.cavefm.radio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.brain.AiProviderRegistry
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.LocalLanAiConfig
import com.cavefm.brain.ProviderException
import com.cavefm.brain.SynthesisPurpose
import com.cavefm.brain.TtsPrompt
import com.cavefm.brain.VoicePipeline
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.ListeningHistoryEntity
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationSettings
import com.cavefm.telemetry.ProductionPreview
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.screens.buildRedactedTimelineReport
import com.cavefm.ui.screens.parseDedicationWindow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.pow

/** NEW-10..NEW-14, NEW-16, NEW-18, NEW-19, NEW-20 comprehensive suite. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProgramAndOffline42Test {
    private fun inMemoryDb(): CaveFmDatabase =
        Room
            .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), CaveFmDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    @Test
    fun new10_listeningHistoryOffByDefaultStarsAndPrunes() =
        runTest {
            assertFalse(StationSettings().listeningHistoryEnabled)
            val db = inMemoryDb()
            try {
                val dao = db.listeningHistoryDao()
                dao.insert(
                    ListeningHistoryEntity(
                        trackId = "t1",
                        title = "Nightcall",
                        artist = "Kavinsky",
                        sourceType = "LOCAL_FOLDER",
                        playedAtEpochMs = 1_000L,
                    ),
                )
                val id2 =
                    dao.insert(
                        ListeningHistoryEntity(
                            trackId = "t2",
                            title = "Opr",
                            artist = "Gesaffelstein",
                            sourceType = "SPOTIFY",
                            playedAtEpochMs = 10_000L,
                        ),
                    )
                dao.setFavorite(id2, true)
                assertTrue(
                    dao
                        .observeAll()
                        .first()
                        .first { it.id == id2 }
                        .favorite,
                )
                assertEquals(1, dao.pruneOlderThan(5_000L))
                dao.delete(id2)
                assertTrue(dao.observeAll().first().isEmpty())
            } finally {
                db.close()
            }
        }

    @Test
    fun new11_weeklyShowOvernightDstConflictsAndOverridePriority() {
        val zone = ZoneId.of("Europe/Athens")
        val fri = WeeklyShow("Friday Tape", listOf(5), 22 * 60, 1 * 60, "Echo", allowedSources = listOf("LOCAL_FOLDER"))
        val tFri2330 = ZonedDateTime.of(2026, 12, 25, 23, 30, 0, 0, zone)
        val tSat0030 = ZonedDateTime.of(2026, 12, 26, 0, 30, 0, 0, zone)
        val tSat0100 = ZonedDateTime.of(2026, 12, 26, 1, 0, 0, 0, zone)

        assertTrue(fri.activeAt(tFri2330) && fri.activeAt(tSat0030) && !fri.activeAt(tSat0100))
        assertNotNull(WeeklyShowScheduler.activeShow(listOf(fri), tFri2330, null, false, MusicSourceType.LOCAL_FOLDER))
        assertNull(WeeklyShowScheduler.activeShow(listOf(fri), tFri2330, null, false, MusicSourceType.SPOTIFY))
        assertNull(WeeklyShowScheduler.activeShow(listOf(fri), tFri2330, "Static", false, MusicSourceType.LOCAL_FOLDER))
        assertNull(WeeklyShowScheduler.activeShow(listOf(fri), tFri2330, null, true, MusicSourceType.LOCAL_FOLDER))

        val dstShow = WeeklyShow("Night Owl", listOf(7), 2 * 60, 5 * 60, "Echo")
        val early = ZonedDateTime.of(2026, 10, 25, 3, 30, 0, 0, zone).withEarlierOffsetAtOverlap()
        val late = ZonedDateTime.of(2026, 10, 25, 3, 30, 0, 0, zone).withLaterOffsetAtOverlap()
        assertEquals(WeeklyShowScheduler.occurrenceKey(dstShow, early), WeeklyShowScheduler.occurrenceKey(dstShow, late))

        val satEarly = WeeklyShow("Sat Chill", listOf(6), 0, 2 * 60, "Vex")
        assertEquals(listOf("Friday Tape" to "Sat Chill"), WeeklyShowScheduler.conflicts(listOf(fri, satEarly)))
    }

    @Test
    fun new12_new13_new14_columnsFeedbackUndoAndDedicationWindow() {
        val tmpl = ColumnScheduler.TEMPLATES.first()
        val topics = ColumnScheduler.topicsFor(tmpl.id)
        var st = ColumnState()
        val t1 = ColumnScheduler.topicFor(st, tmpl, topics, seed = 7L)
        st = ColumnScheduler.onAired(st, t1)
        assertNotEquals(t1, ColumnScheduler.topicFor(st, tmpl, topics, seed = 7L))
        assertFalse(ColumnScheduler.due(st.copy(tracksSince = 20), tmpl, quotaExhausted = true))
        val slots =
            HourRehearsalSimulator.simulateHour(
                21,
                List(12) { 200 },
                DefaultStationBible.defaultPersonas,
                FormatClockConfig(),
                columnConfigs = listOf(ColumnConfig(tmpl.id, true, 4)),
            )
        assertTrue(slots.any { it.explanation.contains("Column") })

        val store = ListenerFeedbackStore(FakeKeyValueStore(), FakeClock())
        var cfg = StationSettings(formatClock = FormatClockConfig(maxScriptWords = 65))
        assertTrue(store.vote("b1", "shorter"))
        assertFalse(store.vote("b1", "shorter"))
        assertNull(store.proposal(cfg.formatClock))
        store.vote("b2", "shorter")
        store.vote("b3", "shorter")
        val prop = store.proposal(cfg.formatClock)!!
        assertEquals(65, prop.oldValue)
        assertEquals(55, prop.newValue)
        cfg = store.applyProposal(prop, cfg).copy(stationName = "Custom")
        cfg = store.undoLastApplied(cfg)
        assertEquals(65, cfg.formatClock.maxScriptWords)
        assertEquals("Custom", cfg.stationName)

        val zone = ZoneId.of("Europe/Athens")
        val wStart = ZonedDateTime.of(2026, 12, 26, 23, 0, 0, 0, zone).toInstant().toEpochMilli()
        val wEnd = ZonedDateTime.of(2026, 12, 26, 23, 15, 0, 0, zone).toInstant().toEpochMilli()
        val item =
            ShoutoutItem(id = 1, sender = "N", message = "Hi", requestedTrackUri = "uri:B", windowStartMs = wStart, windowEndMs = wEnd)
        assertFalse(DirectorReducer.inWindow(item, wStart - 60_000L))
        assertTrue(DirectorReducer.inWindow(item, wStart + 180_000L))
        assertFalse(DirectorReducer.inWindow(item, wEnd))
        val parsed = parseDedicationWindow("23:30", "00:30", tomorrow = false, zoneIdStr = "Europe/Athens")
        assertNull(parsed.error)
        assertTrue(parsed.endMs!! > parsed.startMs!!)
        assertNotNull(parseDedicationWindow("23:30", "", tomorrow = false, zoneIdStr = "Europe/Athens").error)
    }

    @Test
    fun new16_new18_new19_new20_offlineStrictLimiterPreviewAndTimeline() =
        runTest {
            val pipeline =
                VoicePipeline(
                    cloud = GeminiTtsClient(OkHttpClient()),
                    currentRouter = { GeminiRouter(emptyList(), emptyList(), emptyList(), FakeClock()) },
                    local = { AiProviderRegistry(emptyList(), emptyList()) },
                    clock = FakeClock(),
                    offlineStrict = { true },
                )
            val err =
                runCatching {
                    pipeline.render(LocalLanAiConfig(), TtsPrompt("n", "Hi", "Charon"), SynthesisPurpose.LIVE)
                }.exceptionOrNull()
            assertTrue("Expected ProviderException offline block, got $err", err is ProviderException)

            val boost = 10.0.pow(6.0 / 20.0).toFloat()
            val pcm = FloatArray(4096) { i -> kotlin.math.sin(i * 0.1).toFloat() * boost }
            val limited = DynamicsProcessor.limit(pcm, ceilingDb = -1.5)
            assertTrue(limited.all { it.isFinite() } && limited.maxOf { abs(it) } <= 0.85f)

            val est = ProductionPreview.estimate(6, 4, 10, 25, false, null, "€")
            assertEquals(10, est.requested)
            assertEquals(6, est.newTexts)
            assertTrue(est.nightReserveProtected && est.cost == "άγνωστο κόστος")
            val priced = ProductionPreview.estimate(6, 4, 4, 25, false, 0.01f, "€")
            assertTrue(priced.budgetAtRisk && priced.cost == "0.12 €")

            val db = inMemoryDb()
            try {
                db.breakDecisionDao().upsert(
                    BreakDecisionEntity("d1", null, 1000L, "SPOTIFY", "ok", "MONITORING", null, "rejected", "quiet"),
                )
                db.breakDecisionDao().upsert(
                    BreakDecisionEntity("d2", null, 2000L, "LOCAL_FOLDER", "lost", "MONITORING", null, "rejected", "output_lost"),
                )
                val rows = db.breakDecisionDao().recent(10).first()
                assertEquals(2, rows.size)
                val report = buildRedactedTimelineReport(rows, emptyList(), mapOf("events" to 1))
                assertTrue(report.contains("quiet") && report.contains("output_lost") && !report.contains("AIza"))
            } finally {
                db.close()
            }
        }
}
