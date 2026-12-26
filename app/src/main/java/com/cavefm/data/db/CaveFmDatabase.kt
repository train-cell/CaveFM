package com.cavefm.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * CaveFM relational store. Opened with SQLite WAL journaling for
 * flash-friendly 24/7 durability on an always-plugged Android host.
 */
@Database(
    entities = [
        BreakEvent::class,
        RequestEvent::class,
        BroadcastLogEntity::class,
        KeyMetricEntity::class,
        PersonaEntity::class,
        ShoutoutEntity::class,
        UsedHeadlineEntity::class,
        TelemetrySampleEntity::class,
        ListeningHistoryEntity::class,
        GuestDedicationEntity::class,
        BreakDecisionEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class CaveFmDatabase : RoomDatabase() {
    abstract fun ledger(): StationLedger

    abstract fun broadcastLogDao(): BroadcastLogDao

    abstract fun keyMetricDao(): KeyMetricDao

    abstract fun personaDao(): PersonaDao

    abstract fun shoutoutDao(): ShoutoutDao

    abstract fun usedHeadlineDao(): UsedHeadlineDao

    abstract fun telemetrySampleDao(): TelemetrySampleDao

    abstract fun listeningHistoryDao(): ListeningHistoryDao

    abstract fun guestDedicationDao(): GuestDedicationDao

    abstract fun breakDecisionDao(): BreakDecisionDao

    companion object {
        val UPGRADE_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS break_events (breakId TEXT NOT NULL," +
                            "startedMs INTEGER NOT NULL," +
                            "status TEXT NOT NULL," +
                            "automatic INTEGER NOT NULL," +
                            "segment TEXT NOT NULL," +
                            "readyMs INTEGER," +
                            "playedMs INTEGER," +
                            "endedMs INTEGER," +
                            "source TEXT," +
                            "marginMs INTEGER," +
                            "llmMs INTEGER," +
                            "ttsMs INTEGER," +
                            "dspMs INTEGER," +
                            "model TEXT," +
                            "voice TEXT," +
                            "reason TEXT," +
                            "PRIMARY KEY(breakId))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS requests (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
                            "timeMs INTEGER NOT NULL," +
                            "keyId TEXT NOT NULL," +
                            "model TEXT NOT NULL," +
                            "purpose TEXT NOT NULL," +
                            "outcome TEXT NOT NULL," +
                            "latencyMs INTEGER)",
                    )
                    db.execSQL(
                        "ALTER TABLE broadcast_log ADD COLUMN breakId TEXT",
                    )
                    db.execSQL(
                        "ALTER TABLE broadcast_log ADD COLUMN peakDb REAL",
                    )
                    db.execSQL(
                        "ALTER TABLE broadcast_log ADD COLUMN lufs REAL",
                    )
                    db.execSQL(
                        "ALTER TABLE broadcast_log ADD COLUMN underruns INTEGER",
                    )
                    db.execSQL(
                        "ALTER TABLE broadcast_log ADD COLUMN savedPath TEXT",
                    )
                    db.execSQL(
                        "ALTER TABLE shoutout_queue ADD COLUMN expiresMs INTEGER",
                    )
                    db.execSQL(
                        "ALTER TABLE shoutout_queue ADD COLUMN priority INTEGER",
                    )
                    db.execSQL(
                        "ALTER TABLE shoutout_queue ADD COLUMN failure TEXT",
                    )
                    db.execSQL(
                        "ALTER TABLE shoutout_queue ADD COLUMN recording TEXT",
                    )
                }
            }
        const val NAME = "cavefm.db"

        /** v3: listening history, guest dedications, break decisions, and dedication windows/privacy. */
        val UPGRADE_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS listening_history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
                            "trackId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL," +
                            "sourceType TEXT NOT NULL DEFAULT '', playedAtEpochMs INTEGER NOT NULL," +
                            "favorite INTEGER NOT NULL DEFAULT 0)",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS guest_dedications (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
                            "guestToken TEXT NOT NULL DEFAULT '', requestId TEXT NOT NULL DEFAULT ''," +
                            "sender TEXT NOT NULL DEFAULT '', message TEXT NOT NULL," +
                            "createdAtEpochMs INTEGER NOT NULL, expiresEpochMs INTEGER," +
                            "status TEXT NOT NULL DEFAULT 'pending', allowAiProvider INTEGER NOT NULL DEFAULT 0," +
                            "shoutoutId INTEGER)",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS break_decisions (decisionId TEXT NOT NULL PRIMARY KEY," +
                            "breakId TEXT, createdAtEpochMs INTEGER NOT NULL, source TEXT NOT NULL," +
                            "outputState TEXT NOT NULL, phase TEXT NOT NULL, segment TEXT," +
                            "outcome TEXT NOT NULL, reason TEXT NOT NULL, deadlineMs INTEGER," +
                            "readyMs INTEGER, voiceBudgetUsedSec REAL)",
                    )
                    db.execSQL("ALTER TABLE shoutout_queue ADD COLUMN windowStartMs INTEGER")
                    db.execSQL("ALTER TABLE shoutout_queue ADD COLUMN windowEndMs INTEGER")
                    db.execSQL("ALTER TABLE shoutout_queue ADD COLUMN autoDedication INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE shoutout_queue ADD COLUMN allowAiProvider INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE shoutout_queue ADD COLUMN requestId TEXT")
                }
            }
    }
}
