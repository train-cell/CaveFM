package com.cavefm.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "break_events")
data class BreakEvent(
    @PrimaryKey val breakId: String,
    val startedMs: Long,
    val status: String,
    val automatic: Boolean,
    val segment: String,
    val readyMs: Long? = null,
    val playedMs: Long? = null,
    val endedMs: Long? = null,
    val source: String? = null,
    val marginMs: Long? = null,
    val llmMs: Long? = null,
    val ttsMs: Long? = null,
    val dspMs: Long? = null,
    val model: String? = null,
    val voice: String? = null,
    val reason: String? = null,
)

@Entity(tableName = "requests")
data class RequestEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val keyId: String,
    val model: String,
    val purpose: String,
    val outcome: String,
    val latencyMs: Long?,
)

@Dao
interface StationLedger {
    @Upsert suspend fun write(event: BreakEvent)

    @Query("SELECT * FROM break_events WHERE startedMs >= :since ORDER BY startedMs DESC")
    fun events(since: Long): Flow<List<BreakEvent>>

    @Query("DELETE FROM break_events WHERE startedMs < :since")
    suspend fun pruneEvents(since: Long)

    @Insert suspend fun request(event: RequestEvent)

    @Query("SELECT * FROM requests WHERE timeMs >= :since ORDER BY timeMs DESC")
    fun usage(since: Long): Flow<List<RequestEvent>>

    @Query("DELETE FROM requests WHERE timeMs < :since")
    suspend fun pruneRequests(since: Long)

    @Query("SELECT * FROM telemetry_samples WHERE sampledAtEpochMs >= :since ORDER BY sampledAtEpochMs")
    fun samples(since: Long): Flow<List<TelemetrySampleEntity>>

    @Query("UPDATE broadcast_log SET savedPath = :path WHERE id = :id")
    suspend fun save(
        id: Long,
        path: String?,
    )

    @Query("SELECT * FROM broadcast_log WHERE savedPath IS NOT NULL ORDER BY createdAtEpochMs DESC")
    fun saved(): Flow<List<BroadcastLogEntity>>

    @Query("SELECT * FROM broadcast_log WHERE createdAtEpochMs >= :since AND breakId IS NOT NULL ORDER BY createdAtEpochMs DESC")
    fun aired(since: Long): Flow<List<BroadcastLogEntity>>

    @Query("UPDATE shoutout_queue SET consumed=1 WHERE id=:id AND consumed=0")
    suspend fun cancel(id: Long)

    @Query("UPDATE shoutout_queue SET expiresMs=:until, failure=NULL, priority=:priority WHERE id=:id AND consumed=0")
    suspend fun retry(
        id: Long,
        until: Long,
        priority: Long,
    )

    @Query("UPDATE shoutout_queue SET failure=:reason WHERE id=:id AND consumed=0")
    suspend fun failed(
        id: Long,
        reason: String,
    )
}
