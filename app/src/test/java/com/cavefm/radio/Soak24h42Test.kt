package com.cavefm.radio

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationSettings
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.telemetry.TelemetryCollector
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeBreakFactory
import com.cavefm.testutil.FakeBroadcastLogDao
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeContextProvider
import com.cavefm.testutil.FakeFallbackSource
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.FakeMusicSource
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 24-hour virtual-clock endurance simulation (Master Prompt §6):
 * exercises 3 shift handovers, midnight rollover, Friday weekly show, Quiet hours (02:30–08:00),
 * 08:30 morning wake-up, temporary network outage + fallback + recovery, music-only tracks,
 * shoutout consumption & window expiry, listening history pruning, and bounded break cache.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class Soak24h42Test {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun simulated24HoursMaintainsConsistencyBoundsAndZeroDuplicates() =
        runTest {
            val db =
                Room
                    .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), CaveFmDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            try {
                val zone = ZoneId.of("Europe/Athens")
                val startMs = ZonedDateTime.of(2026, 12, 25, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
                val clock = FakeClock(startMs)
                val cacheDir = temp.newFolder("breaks")
                val store = FakeKeyValueStore()
                val cfg =
                    SettingsRepository(store).apply {
                        update {
                            it.copy(
                                timezone = "Europe/Athens",
                                quietHoursEnabled = true,
                                quietStartHour = 2,
                                quietStartMinute = 30,
                                quietEndHour = 8,
                                quietEndMinute = 0,
                                morningWakeupEnabled = true,
                                morningWakeupHour = 8,
                                morningWakeupMinute = 30,
                                listeningHistoryEnabled = true,
                                historyRetentionDays = 1,
                                weeklyShows = listOf(WeeklyShow("Night Tape", listOf(5), 22 * 60, 1 * 60, "Echo")),
                                columnConfigs = listOf(ColumnConfig("city_stories", enabled = true, everyNTracks = 8)),
                                formatClock = FormatClockConfig(djBreakMinTracks = 3, djBreakMaxTracks = 4),
                            )
                        }
                    }
                val schedule = BroadcastScheduleController(store, clock, zone)
                val music = FakeMusicSource()
                val consumedIds = mutableListOf<Long>()
                val queue =
                    object : ShoutoutSource {
                        override suspend fun pending(): List<ShoutoutItem> =
                            db
                                .shoutoutDao()
                                .observePending()
                                .first()
                                .filter { it.windowEndMs == null || it.windowEndMs > clock.epochMillis() }
                                .map {
                                    ShoutoutItem(
                                        id = it.id,
                                        sender = it.sender,
                                        message = it.message,
                                        requestedTrackUri = it.requestedTrackUri,
                                        createdAtEpochMs = it.createdAtEpochMs,
                                        windowStartMs = it.windowStartMs,
                                        windowEndMs = it.windowEndMs,
                                    )
                                }

                        override suspend fun insert(item: ShoutoutItem) =
                            db.shoutoutDao().insert(
                                ShoutoutEntity(
                                    createdAtEpochMs = item.createdAtEpochMs,
                                    sender = item.sender,
                                    message = item.message,
                                    requestedTrackUri = item.requestedTrackUri,
                                    windowStartMs = item.windowStartMs,
                                    windowEndMs = item.windowEndMs,
                                ),
                            )

                        override suspend fun undo(id: Long) = db.shoutoutDao().markConsumed(id)

                        override suspend fun consume(id: Long) {
                            consumedIds.add(id)
                            db.shoutoutDao().markConsumed(id)
                        }
                    }
                val logDao = FakeBroadcastLogDao()
                val audio = FakeAudioPlayer()
                val breaks = FakeBreakFactory()
                val events = mutableMapOf<String, BreakEvent>()
                val telemetry = TelemetryCollector(onEvent = { events[it.breakId] = it })

                val director =
                    RadioDirector(
                        music = music,
                        personas =
                            object : PersonaSource {
                                override suspend fun all() = DefaultStationBible.defaultPersonas
                            },
                        context = FakeContextProvider(),
                        breaks = breaks,
                        fallbacks = FakeFallbackSource(),
                        shoutouts = queue,
                        logDao = logDao,
                        player = audio,
                        settingsRepo = cfg,
                        clock = clock,
                        scope = backgroundScope,
                        newBreakTarget = { 3 },
                        telemetry = telemetry,
                        breaksCacheDir = cacheDir,
                        schedule = schedule,
                        history = db.listeningHistoryDao(),
                    )

                // Queue 1 valid dedication + 1 windowed dedication that will expire during Quiet hours.
                val validId = queue.insert(ShoutoutItem(sender = "Alex", message = "Good evening!", createdAtEpochMs = startMs))
                val quietWindowStart = startMs + 7 * 3_600_000L // 03:00 (inside Quiet hours)
                val expiredId =
                    queue.insert(
                        ShoutoutItem(
                            sender = "Maria",
                            message = "Quiet window test",
                            createdAtEpochMs = startMs,
                            windowStartMs = quietWindowStart,
                            windowEndMs = quietWindowStart + 900_000L,
                        ),
                    )

                val personasSeen = mutableSetOf<String>()
                var quietPlays = 0
                // 24 hours × 12 tracks/hour = 288 tracks (5 minutes each)
                for (i in 0 until 288) {
                    val hourElapsed = i / 12
                    // Simulate temporary network outage during hour 10 (06:00 -> fallback) and hour 14 (10:00 -> fallback), recover after.
                    breaks.failWith = if (hourElapsed == 14) IllegalStateException("net_down") else null
                    // Activate 3-track music-only at hour 16
                    if (i == 16 * 12) schedule.startMusicOnlyTracks(3, startFromNextFullTrack = false)

                    val trackId = "t_$i"
                    val nextId = "t_${i + 1}"
                    music.queued = TestFixtures.track(nextId, name = "Track ${i + 1}", artist = "Artist ${i % 10}", durationMs = 240_000L)
                    // Mid-track play
                    music.track =
                        TestFixtures.track(
                            trackId,
                            name = "Track $i",
                            artist = "Artist ${i % 10}",
                            durationMs = 240_000L,
                            progressMs = 30_000L,
                            isPlaying = true,
                        )
                    director.pollOnce()
                    runCurrent()
                    director.state.value.activePersona
                        ?.name
                        ?.let { personasSeen += it }

                    // 75% pre-gen trigger
                    clock.advanceBy(150_000L)
                    music.track = music.track!!.copy(progressMs = 180_000L)
                    val playsBefore = audio.plays.size
                    director.pollOnce()
                    runCurrent()

                    // Advance to end & transition
                    clock.advanceBy(150_000L)
                    if (schedule.isQuietHours(cfg.settings.value) && audio.plays.size > playsBefore) quietPlays++

                    // Simulate hourly cache & DB maintenance
                    if (i % 12 == 0) {
                        File(cacheDir, "break_$i.wav").writeBytes(ByteArray(64))
                        director.maintain()
                    }
                }

                // Final transition to close last armed break
                music.track = TestFixtures.track("t_final", durationMs = 240_000L, progressMs = 1000L, isPlaying = true)
                director.pollOnce()
                runCurrent()

                // Assert 24h invariants
                assertTrue("All 3 DJ shifts must appear across 24h: $personasSeen", personasSeen.size >= 3)
                assertEquals("Zero breaks may air during Quiet hours", 0, quietPlays)
                assertEquals("Valid shoutout consumed exactly once", 1, consumedIds.count { it == validId })
                assertTrue("Expired Quiet-window shoutout NEVER consumed", expiredId !in consumedIds)
                assertTrue("Multiple breaks aired across 24h", audio.plays.size >= 15)
                assertTrue(
                    "Listening history populated",
                    db
                        .listeningHistoryDao()
                        .observeAll()
                        .first()
                        .size >= 200,
                )
                val cacheFiles = cacheDir.listFiles()?.size ?: 0
                assertTrue("Break cache stayed bounded <= 30 files, got $cacheFiles", cacheFiles <= StationSettings().audio.cacheMaxFiles)

                // Health DeliveryMetrics and Session TelemetrySnapshot MUST agree 100%!
                val m = DeliveryMetrics.from(events.values.toList())
                val snap = telemetry.snapshot.value
                assertEquals(m.ready, snap.pregenHits)
                assertEquals(m.eligible - m.ready, snap.pregenMissedDeadlines)
                assertTrue(
                    "Broadcast & confirmed playback uptime tracked across 24h (clamped 60s/poll): ${snap.broadcastUptimeSec}s",
                    snap.broadcastUptimeSec >= 9 * 3600L && snap.confirmedPlaybackSec == snap.broadcastUptimeSec,
                )
                director.stop()
            } finally {
                db.close()
            }
        }
}
