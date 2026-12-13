package com.cavefm.data.db

import androidx.room.Room
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Real SQLite tests (no mocks): WAL journaling, broadcast-log round-trip,
 * 30-day retention pruning, and headline dedup — all against a real database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaveFmDatabaseTest {
    private fun context() =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()

    private fun buildDb(): CaveFmDatabase =
        Room
            .inMemoryDatabaseBuilder(context(), CaveFmDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun fileDb(name: String): CaveFmDatabase =
        Room
            .databaseBuilder(context(), CaveFmDatabase::class.java, name)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .allowMainThreadQueries()
            .build()

    @Test
    fun walJournalModeIsActiveOnFileDatabase() {
        val db = fileDb("cavefm-wal-check.db")
        db.query("PRAGMA journal_mode", emptyArray()).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("wal", cursor.getString(0).lowercase())
        }
        db.close()
    }

    @Test
    fun broadcastLogRoundTripsAndPrunes() =
        runTest {
            val db = buildDb()
            val clock = FakeClock()
            val dao = db.broadcastLogDao()

            dao.insert(
                BroadcastLogEntity(
                    createdAtEpochMs = clock.epochMillis(),
                    shiftId = "night",
                    personaName = "Echo",
                    segmentType = "TRACK_BRIDGE",
                    prevTrack = "Kavinsky - Nightcall",
                    nextTrack = "Gesaffelstein - Opr",
                    transcript = "Βράδυ στην πόλη...",
                    avoidSummary = "22:10 | \"Βράδυ στην πόλη...\" | topic:night",
                    llmModel = "gemini-3.8-flash",
                    llmKeyId = "key_0",
                    ttsModel = "gemini-3.8-flash-tts",
                    ttsKeyId = "key_0",
                    llmMs = 900,
                    ttsMs = 1200,
                    dspMs = 12,
                    durationSec = 8.4f,
                    audioFilePath = "/cache/breaks/1.wav",
                ),
            )

            val recent = dao.recent(10).first()
            assertEquals(1, recent.size)
            assertEquals("Echo", recent.single().personaName)
            assertEquals("Kavinsky - Nightcall", recent.single().prevTrack)

            // Prune everything older than 30 days from "now".
            clock.advanceBy(31L * 24 * 60 * 60 * 1000)
            val pruned = dao.pruneOlderThan(clock.epochMillis())
            assertEquals(1, pruned)
            assertEquals(0, dao.count())
            db.close()
        }

    @Test
    fun usedHeadlinesDeduplicate() =
        runTest {
            val db = buildDb()
            val dao = db.usedHeadlineDao()

            assertTrue(!dao.exists("hash-1"))
            dao.insert(UsedHeadlineEntity("hash-1", "Headline A", 1000L))
            assertTrue(dao.exists("hash-1"))
            // IGNORE strategy: second insert must not duplicate or throw.
            dao.insert(UsedHeadlineEntity("hash-1", "Headline A", 2000L))
            assertEquals(1, dao.count())
            db.close()
        }
}
