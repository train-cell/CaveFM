package com.cavefm.radio

import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.model.ArmedBreak

/**
 * FIX-22 & NEW-14: Single shared status derivation for a queued dedication
 * across On Air (NextCue), Studio (ProgramPreview & ShoutoutInboxCard),
 * active counters, and Couch Remote.
 */
enum class ShoutoutDisplayStatus {
    SPEAKING,
    ARMED_READY,
    WAITING_OUTPUT,
    WAITING_MUTED,
    FAILED_RETRYABLE,
    EXPIRED,
    WAITING_WINDOW,
    WAITING_TARGET,
    QUEUED,
    CONSUMED,
}

object ShoutoutStatusResolver {
    fun resolve(
        item: ShoutoutEntity,
        armed: ArmedBreak?,
        speaking: ArmedBreak?,
        outputLost: Boolean,
        muted: Boolean,
        nowMs: Long,
    ): ShoutoutDisplayStatus =
        when {
            item.consumed -> ShoutoutDisplayStatus.CONSUMED
            speaking?.shoutoutId == item.id -> ShoutoutDisplayStatus.SPEAKING
            armed?.shoutoutId == item.id -> ShoutoutDisplayStatus.ARMED_READY
            item.expiresMs != null && item.expiresMs <= nowMs -> ShoutoutDisplayStatus.EXPIRED
            item.windowEndMs != null && item.windowEndMs <= nowMs -> ShoutoutDisplayStatus.EXPIRED
            item.failure != null -> ShoutoutDisplayStatus.FAILED_RETRYABLE
            outputLost -> ShoutoutDisplayStatus.WAITING_OUTPUT
            muted -> ShoutoutDisplayStatus.WAITING_MUTED
            item.windowStartMs != null && nowMs < item.windowStartMs -> ShoutoutDisplayStatus.WAITING_WINDOW
            item.requestedTrackUri != null -> ShoutoutDisplayStatus.WAITING_TARGET
            else -> ShoutoutDisplayStatus.QUEUED
        }

    /** Whether this item counts toward the active pending badge/counter. */
    fun isActiveCountable(
        item: ShoutoutEntity,
        nowMs: Long,
    ): Boolean {
        if (item.consumed) return false
        if (item.expiresMs != null && item.expiresMs <= nowMs) return false
        if (item.windowEndMs != null && item.windowEndMs <= nowMs) return false
        return true
    }

    /** Retry is shown ONLY where retrying can genuinely succeed. */
    fun canRetry(status: ShoutoutDisplayStatus): Boolean =
        status == ShoutoutDisplayStatus.FAILED_RETRYABLE || status == ShoutoutDisplayStatus.EXPIRED
}
