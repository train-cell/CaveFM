package com.cavefm.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "broadcast_log")
data class BroadcastLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtEpochMs: Long,
    val shiftId: String,
    val personaName: String,
    val segmentType: String,
    val prevTrack: String?,
    val nextTrack: String?,
    val transcript: String,
    val avoidSummary: String?,
    val llmModel: String,
    val llmKeyId: String,
    val ttsModel: String,
    val ttsKeyId: String,
    val llmMs: Long,
    val ttsMs: Long,
    val dspMs: Long,
    val durationSec: Float,
    val audioFilePath: String?,
    val breakId: String? = null,
    val peakDb: Float? = null,
    val lufs: Float? = null,
    val underruns: Int? = null,
    val savedPath: String? = null,
)

@Entity(tableName = "key_metrics", primaryKeys = ["keyId", "modelName"])
data class KeyMetricEntity(
    val keyId: String,
    val modelName: String,
    val successCount: Int = 0,
    val error429Rpm: Int = 0,
    val error429Rpd: Int = 0,
    val errorOther: Int = 0,
    val lastUsedEpochMs: Long = 0,
    val cooldownUntilEpochMs: Long = 0,
)

@Entity(tableName = "personas")
data class PersonaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val subtitle: String,
    val startHour: Int,
    val endHour: Int,
    val voiceName: String,
    val fallbackVoiceName: String?,
    val fxPreset: String,
    val directorsNote: String,
    val styleRules: String,
    val languageOverride: String?,
    val assignedPlaylistUri: String?,
    val assignedPlaylistName: String?,
    val isDefault: Boolean,
    val enabled: Boolean,
)

@Entity(tableName = "shoutout_queue")
data class ShoutoutEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtEpochMs: Long,
    val sender: String,
    val message: String,
    val requestedTrackUri: String?,
    val consumed: Boolean = false,
    val expiresMs: Long? = null,
    val priority: Long? = null,
    val failure: String? = null,
    val recording: String? = null,
    // NEW-14: optional air window in station-zone epoch millis; null = no window.
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    // FIX-02 / NEW-15 / FIX-21: auto-dedication marker, AI consent, and idempotency key.
    val autoDedication: Boolean = false,
    val allowAiProvider: Boolean = true,
    val requestId: String? = null,
)

@Entity(tableName = "used_headlines")
data class UsedHeadlineEntity(
    @PrimaryKey val headlineHash: String,
    val title: String,
    val usedAtEpochMs: Long,
)

@Entity(tableName = "telemetry_samples")
data class TelemetrySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sampledAtEpochMs: Long,
    val batteryPct: Int,
    val batteryTempC: Float,
    val diskFreeMb: Long,
    val memoryRssMb: Long,
    val pregenP95Ms: Long,
)
