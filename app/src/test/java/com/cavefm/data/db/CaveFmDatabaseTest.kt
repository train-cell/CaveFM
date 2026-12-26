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
            .addMigrations(CaveFmDatabase.UPGRADE_1_2, CaveFmDatabase.UPGRADE_2_3)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .allowMainThreadQueries()
            .build()

    @Test
    fun upgradeFromReleasedSchemaKeepsQueueAndAllowsNewWrites() =
        runTest {
            val name = "upgrade.db"
            context().deleteDatabase(name)
            val schema = java.io.File("schemas/com.cavefm.data.db.CaveFmDatabase/1.json")
            val tables =
                org.json
                    .JSONObject(schema.readText())
                    .getJSONObject("database")
                    .getJSONArray("entities")
            context().openOrCreateDatabase(name, 0, null).use { sql ->
                repeat(tables.length()) {
                    val table = tables.getJSONObject(it)
                    sql.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                sql.execSQL("INSERT INTO shoutout_queue VALUES (8, 999, 'N', 'Hello', NULL, 0)")
                sql.version = 1
            }
            val db = fileDb(name)
            try {
                assertEquals(
                    "Hello",
                    db
                        .shoutoutDao()
                        .observePending()
                        .first()
                        .single()
                        .message,
                )
                db.ledger().write(BreakEvent("test", 11, "planned", true, "TRACK_BRIDGE"))
                assertEquals(
                    "planned",
                    db
                        .ledger()
                        .events(0)
                        .first()
                        .single()
                        .status,
                )
            } finally {
                db.close()
            }
        }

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

            // Prune everything older than 30 days from "now": 31d row deleted, 29d row kept.
            dao.insert(
                BroadcastLogEntity(
                    createdAtEpochMs = clock.epochMillis() + 2L * 24 * 60 * 60 * 1000,
                    shiftId = "morning",
                    personaName = "Static",
                    segmentType = "STINGER",
                    prevTrack = null,
                    nextTrack = null,
                    transcript = "Κρατάμε το νεότερο",
                    avoidSummary = null,
                    llmModel = "m",
                    llmKeyId = "k",
                    ttsModel = "t",
                    ttsKeyId = "k",
                    llmMs = 10,
                    ttsMs = 20,
                    dspMs = 5,
                    durationSec = 3f,
                    audioFilePath = null,
                ),
            )
            clock.advanceBy(31L * 24 * 60 * 60 * 1000)
            val cutoff = clock.epochMillis() - 30L * 24 * 60 * 60 * 1000
            val pruned = dao.pruneOlderThan(cutoff)
            assertEquals(1, pruned)
            assertEquals(1, dao.count())
            db.close()
        }

    @Test
    fun keyMetricsShoutoutsAndPersonasCrudPersistCleanly() =
        runTest {
            val db = buildDb()
            // Key metrics upsert
            val km = db.keyMetricDao()
            km.upsert(KeyMetricEntity("key_0", "gemini-3.8-flash", successCount = 3))
            km.upsert(KeyMetricEntity("key_0", "gemini-3.8-flash", successCount = 5, error429Rpm = 1))
            val storedMetric = km.get("key_0", "gemini-3.8-flash")!!
            assertEquals(5, storedMetric.successCount)
            assertEquals(1, storedMetric.error429Rpm)

            // Shoutout FIFO dequeue + consumed update
            val so = db.shoutoutDao()
            val id1 = so.insert(ShoutoutEntity(createdAtEpochMs = 100, sender = "A", message = "First", requestedTrackUri = null))
            val id2 = so.insert(ShoutoutEntity(createdAtEpochMs = 200, sender = "B", message = "Second", requestedTrackUri = null))
            assertEquals(listOf(id1, id2), so.observePending().first().map { it.id })
            so.markConsumed(id1)
            assertEquals(listOf(id2), so.observePending().first().map { it.id })

            // Personas CRUD via PersonaRepository
            val repo =
                com.cavefm.data.repo
                    .PersonaRepository(db.personaDao())
            repo.seedDefaultsIfEmpty()
            assertEquals(3, repo.observePersonas().first().size)
            val customId =
                repo.upsert(
                    com.cavefm.domain.model.DjPersona(
                        name = "Nyx",
                        subtitle = "Custom",
                        startHour = 1,
                        endHour = 5,
                        assignedPlaylistUri = "spotify:playlist:nyx",
                    ),
                )
            val loaded = repo.getById(customId)!!
            assertEquals("spotify:playlist:nyx", loaded.assignedPlaylistUri)
            repo.upsert(loaded.copy(directorsNote = "Updated note"))
            assertEquals("Updated note", repo.getById(customId)!!.directorsNote)
            repo.delete(loaded)
            assertEquals(3, repo.observePersonas().first().size)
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

    @Test
    fun upgradeFromV2ToV3PreservesRowsAndEnablesNewTables() =
        runTest {
            val name = "upgrade_v2_v3.db"
            context().deleteDatabase(name)
            val schema = java.io.File("schemas/com.cavefm.data.db.CaveFmDatabase/2.json")
            val tables =
                org.json
                    .JSONObject(schema.readText())
                    .getJSONObject("database")
                    .getJSONArray("entities")
            context().openOrCreateDatabase(name, 0, null).use { sql ->
                repeat(tables.length()) {
                    val table = tables.getJSONObject(it)
                    sql.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                sql.execSQL("INSERT INTO shoutout_queue VALUES (12, 1000, 'Maria', 'V2 Message', NULL, 0, NULL, 1, NULL, NULL)")
                sql.version = 2
            }
            val db = fileDb(name)
            try {
                val pending = db.shoutoutDao().observePending().first()
                assertEquals(1, pending.size)
                assertEquals("V2 Message", pending.single().message)
                assertEquals(false, pending.single().autoDedication)
                assertEquals(true, pending.single().allowAiProvider)

                db.listeningHistoryDao().insert(
                    ListeningHistoryEntity(
                        trackId = "t1",
                        title = "Song",
                        artist = "Band",
                        sourceType = "LOCAL_FOLDER",
                        playedAtEpochMs = 5000L,
                    ),
                )
                assertEquals(
                    1,
                    db
                        .listeningHistoryDao()
                        .observeAll()
                        .first()
                        .size,
                )

                db.guestDedicationDao().insert(
                    GuestDedicationEntity(
                        guestToken = "gt1",
                        requestId = "r1",
                        sender = "Alex",
                        message = "Hi!",
                        createdAtEpochMs = 5000L,
                        expiresEpochMs = 9000L,
                    ),
                )
                assertEquals(
                    1,
                    db
                        .guestDedicationDao()
                        .observeAll()
                        .first()
                        .size,
                )

                db.breakDecisionDao().upsert(
                    BreakDecisionEntity("d1", null, 5000L, "SPOTIFY", "ok", "MONITORING", null, "rejected", "quiet"),
                )
                assertEquals(
                    1,
                    db
                        .breakDecisionDao()
                        .recent(10)
                        .first()
                        .size,
                )
            } finally {
                db.close()
            }
        }
}
