package com.cavefm.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** NEW-10: optional local listening history with stars; off by default. */
@Entity(tableName = "listening_history")
data class ListeningHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val title: String,
    val artist: String,
    val sourceType: String = "",
    val playedAtEpochMs: Long,
    val favorite: Boolean = false,
)

/** NEW-15: guest dedications awaiting host review; text-only, never auto-aired. */
@Entity(tableName = "guest_dedications")
data class GuestDedicationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val guestToken: String = "",
    val requestId: String = "",
    val sender: String = "",
    val message: String,
    val createdAtEpochMs: Long,
    val expiresEpochMs: Long?,
    val status: String = "pending", // pending | approved | rejected | expired | revoked
    val allowAiProvider: Boolean = false,
    val shoutoutId: Long? = null,
)

/** NEW-20: local decision timeline covering pre-breakId rejections through final outcomes. */
@Entity(tableName = "break_decisions")
data class BreakDecisionEntity(
    @PrimaryKey val decisionId: String,
    val breakId: String? = null,
    val createdAtEpochMs: Long,
    val source: String,
    val outputState: String,
    val phase: String,
    val segment: String? = null,
    val outcome: String, // rejected | planned | armed | playing | aired | cancelled | failed | unknown
    val reason: String,
    val deadlineMs: Long? = null,
    val readyMs: Long? = null,
    val voiceBudgetUsedSec: Float? = null,
)

@Dao
interface ListeningHistoryDao {
    @Insert suspend fun insert(entry: ListeningHistoryEntity): Long

    @Query("SELECT * FROM listening_history ORDER BY playedAtEpochMs DESC")
    fun observeAll(): Flow<List<ListeningHistoryEntity>>

    @Query("UPDATE listening_history SET favorite = :fav WHERE id = :id")
    suspend fun setFavorite(
        id: Long,
        fav: Boolean,
    )

    @Query("DELETE FROM listening_history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM listening_history WHERE playedAtEpochMs < :cutoff")
    suspend fun pruneOlderThan(cutoff: Long): Int

    @Query("DELETE FROM listening_history")
    suspend fun clear()
}

@Dao
interface GuestDedicationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: GuestDedicationEntity): Long

    @Query("SELECT * FROM guest_dedications ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<GuestDedicationEntity>>

    @Query("SELECT * FROM guest_dedications WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): GuestDedicationEntity?

    @Query("SELECT * FROM guest_dedications WHERE guestToken = :token AND requestId = :requestId LIMIT 1")
    suspend fun findByRequest(
        token: String,
        requestId: String,
    ): GuestDedicationEntity?

    @Query("SELECT * FROM guest_dedications WHERE guestToken = :token ORDER BY createdAtEpochMs DESC LIMIT 20")
    suspend fun listForGuest(token: String): List<GuestDedicationEntity>

    @Query("UPDATE guest_dedications SET message = :message, allowAiProvider = :allowAi WHERE id = :id AND status = 'pending'")
    suspend fun editPending(
        id: Long,
        message: String,
        allowAi: Boolean,
    ): Int

    @Query(
        "UPDATE guest_dedications SET status = 'approved', message = :message, allowAiProvider = :allowAi " +
            "WHERE id = :id AND status = 'pending' AND (expiresEpochMs IS NULL OR expiresEpochMs > :now)",
    )
    suspend fun claimPending(
        id: Long,
        message: String,
        allowAi: Boolean,
        now: Long = 0L,
    ): Int

    @Query("UPDATE guest_dedications SET shoutoutId = :shoutoutId WHERE id = :id")
    suspend fun attachShoutout(
        id: Long,
        shoutoutId: Long,
    ): Int

    @Query(
        "UPDATE guest_dedications SET status = 'approved', allowAiProvider = :allowAi, shoutoutId = :shoutoutId " +
            "WHERE id = :id AND status = 'pending'",
    )
    suspend fun markApproved(
        id: Long,
        allowAi: Boolean,
        shoutoutId: Long,
    ): Int

    @Query("UPDATE guest_dedications SET status = :status WHERE id = :id AND status = 'pending'")
    suspend fun setStatus(
        id: Long,
        status: String,
    ): Int

    @Query(
        "UPDATE guest_dedications SET status = 'expired' WHERE status = 'pending' AND expiresEpochMs IS NOT NULL AND expiresEpochMs <= :now",
    )
    suspend fun expireBefore(now: Long): Int

    @Query("UPDATE guest_dedications SET status = 'revoked' WHERE status = 'pending' AND guestToken = :token")
    suspend fun revokeForToken(token: String): Int
}

@Dao
interface BreakDecisionDao {
    @Upsert suspend fun upsert(entry: BreakDecisionEntity)

    @Query("SELECT * FROM break_decisions ORDER BY createdAtEpochMs DESC LIMIT :limit")
    fun recent(limit: Int = 60): Flow<List<BreakDecisionEntity>>

    @Query("DELETE FROM break_decisions WHERE createdAtEpochMs < :cutoff")
    suspend fun pruneOlderThan(cutoff: Long): Int

    @Query("DELETE FROM break_decisions")
    suspend fun clear()
}
