package com.cavefm.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BroadcastLogDao {
    @Insert
    suspend fun insert(entry: BroadcastLogEntity): Long

    @Query("SELECT * FROM broadcast_log ORDER BY createdAtEpochMs DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<BroadcastLogEntity>>

    @Query("DELETE FROM broadcast_log WHERE createdAtEpochMs < :cutoffEpochMs AND savedPath IS NULL")
    suspend fun pruneOlderThan(cutoffEpochMs: Long): Int

    @Query("SELECT COUNT(*) FROM broadcast_log")
    suspend fun count(): Int
}

@Dao
interface KeyMetricDao {
    @Upsert
    suspend fun upsert(metric: KeyMetricEntity)

    @Query("SELECT * FROM key_metrics ORDER BY keyId, modelName")
    fun observeAll(): Flow<List<KeyMetricEntity>>

    @Query("SELECT * FROM key_metrics WHERE keyId = :keyId AND modelName = :modelName")
    suspend fun get(
        keyId: String,
        modelName: String,
    ): KeyMetricEntity?
}

@Dao
interface PersonaDao {
    @Upsert
    suspend fun upsert(persona: PersonaEntity): Long

    @Delete
    suspend fun delete(persona: PersonaEntity)

    @Query("SELECT * FROM personas ORDER BY isDefault DESC, startHour")
    fun observeAll(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas WHERE id = :id")
    suspend fun getById(id: Long): PersonaEntity?

    @Query("SELECT COUNT(*) FROM personas")
    suspend fun count(): Int
}

@Dao
interface ShoutoutDao {
    @Insert
    suspend fun insert(shoutout: ShoutoutEntity): Long

    @Query("SELECT * FROM shoutout_queue WHERE consumed = 0 ORDER BY priority DESC, createdAtEpochMs, id")
    fun observePending(): Flow<List<ShoutoutEntity>>

    @Query("SELECT * FROM shoutout_queue WHERE requestId = :requestId LIMIT 1")
    suspend fun findByRequestId(requestId: String): ShoutoutEntity?

    @Query("SELECT * FROM shoutout_queue WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ShoutoutEntity?

    @Query("UPDATE shoutout_queue SET consumed = 1 WHERE id = :id")
    suspend fun markConsumed(id: Long)

    @Query("DELETE FROM shoutout_queue WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE shoutout_queue SET failure = NULL WHERE id = :id")
    suspend fun clearFailure(id: Long)

    @Query("DELETE FROM shoutout_queue WHERE consumed = 1")
    suspend fun deleteConsumed()
}

@Dao
interface UsedHeadlineDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(headline: UsedHeadlineEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM used_headlines WHERE headlineHash = :hash)")
    suspend fun exists(hash: String): Boolean

    @Query("SELECT COUNT(*) FROM used_headlines")
    suspend fun count(): Int

    @Query("DELETE FROM used_headlines WHERE usedAtEpochMs < :cutoffEpochMs")
    suspend fun pruneOlderThan(cutoffEpochMs: Long): Int
}

@Dao
interface TelemetrySampleDao {
    @Insert
    suspend fun insert(sample: TelemetrySampleEntity)

    @Query("SELECT * FROM telemetry_samples ORDER BY sampledAtEpochMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<TelemetrySampleEntity>

    @Query("DELETE FROM telemetry_samples WHERE sampledAtEpochMs < :cutoffEpochMs")
    suspend fun pruneOlderThan(cutoffEpochMs: Long): Int
}
