package com.cavefm.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * CaveFM relational store. Opened with SQLite WAL journaling for
 * flash-friendly 24/7 durability on an always-plugged Android host.
 */
@Database(
    entities = [
        BroadcastLogEntity::class,
        KeyMetricEntity::class,
        PersonaEntity::class,
        ShoutoutEntity::class,
        UsedHeadlineEntity::class,
        TelemetrySampleEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class CaveFmDatabase : RoomDatabase() {
    abstract fun broadcastLogDao(): BroadcastLogDao

    abstract fun keyMetricDao(): KeyMetricDao

    abstract fun personaDao(): PersonaDao

    abstract fun shoutoutDao(): ShoutoutDao

    abstract fun usedHeadlineDao(): UsedHeadlineDao

    abstract fun telemetrySampleDao(): TelemetrySampleDao

    companion object {
        const val NAME = "cavefm.db"
    }
}
