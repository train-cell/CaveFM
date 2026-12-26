package com.cavefm.telemetry

import com.cavefm.domain.model.DirectorPhase
import com.cavefm.music.SourceProblem
import com.cavefm.radio.MusicSourceType

enum class ReadinessStatus { STOPPED, READY, WAITING, DEGRADED }

/**
 * FIX-14: One per-source readiness assessment shared by UI, /healthz and webhook.
 * Separates live service, source readiness and confirmed playback, with cause
 * and age of last success; never claims healthy while nothing plays or auth expired.
 */
data class StationReadiness(
    val status: ReadinessStatus,
    val serviceLive: Boolean,
    val sourceType: MusicSourceType,
    val sourceReady: Boolean,
    val playbackConfirmed: Boolean,
    val cause: String?,
    val lastSuccessAgeMs: Long?,
    val outputLost: Boolean,
    val staleSample: Boolean = false,
) {
    val healthy: Boolean get() = status == ReadinessStatus.READY
}

object SourceReadiness {
    const val DEFAULT_STALE_MS = 120_000L

    fun evaluate(
        phase: DirectorPhase,
        sourceType: MusicSourceType,
        problem: SourceProblem?,
        currentTrackPlaying: Boolean,
        outputLost: Boolean,
        lastSuccessEpochMs: Long,
        nowMs: Long,
        spotifyConnected: Boolean = true,
        spotifyReauthRequired: Boolean = false,
        localFolderReady: Boolean = true,
        mediaSessionPermitted: Boolean = true,
        icyUrlValid: Boolean = true,
        staleThresholdMs: Long = DEFAULT_STALE_MS,
    ): StationReadiness {
        val serviceLive = phase != DirectorPhase.STOPPED
        val sourceIssue: String? =
            when {
                problem != null -> problem.kind.name.lowercase()
                sourceType == MusicSourceType.SPOTIFY && spotifyReauthRequired -> "spotify_reauth_required"
                sourceType == MusicSourceType.SPOTIFY && !spotifyConnected -> "spotify_not_connected"
                sourceType == MusicSourceType.LOCAL_FOLDER && !localFolderReady -> "folder_unavailable"
                sourceType == MusicSourceType.MEDIA_SESSION && !mediaSessionPermitted -> "notification_access_missing"
                sourceType == MusicSourceType.ICY_STREAM && !icyUrlValid -> "invalid_stream_url"
                else -> null
            }
        val sourceReady = sourceIssue == null
        val ageMs = if (lastSuccessEpochMs > 0L) (nowMs - lastSuccessEpochMs).coerceAtLeast(0L) else null
        val staleSample = serviceLive && !currentTrackPlaying && ageMs != null && ageMs > staleThresholdMs
        val cause =
            when {
                !serviceLive -> "service_stopped"
                outputLost -> "output_lost"
                sourceIssue != null -> sourceIssue
                staleSample -> "stale_sample"
                !currentTrackPlaying -> "waiting_for_playback"
                else -> null
            }
        val status =
            when {
                !serviceLive -> ReadinessStatus.STOPPED
                outputLost || !sourceReady || staleSample -> ReadinessStatus.DEGRADED
                !currentTrackPlaying -> ReadinessStatus.WAITING
                else -> ReadinessStatus.READY
            }
        return StationReadiness(
            status = status,
            serviceLive = serviceLive,
            sourceType = sourceType,
            sourceReady = sourceReady,
            playbackConfirmed = serviceLive && !outputLost && sourceReady && currentTrackPlaying,
            cause = cause,
            lastSuccessAgeMs = ageMs,
            outputLost = outputLost,
            staleSample = staleSample,
        )
    }
}
