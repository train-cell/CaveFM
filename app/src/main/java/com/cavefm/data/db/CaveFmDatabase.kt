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
    ],
    version = 2,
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
    }
}
