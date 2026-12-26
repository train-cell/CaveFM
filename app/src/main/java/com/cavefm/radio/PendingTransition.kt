package com.cavefm.radio

import com.cavefm.domain.model.TrackInfo

/**
 * FIX-08: Pure state machine for track-change confirmation.
 * Holds an unconfirmed (loading/paused) track transition until the SAME track ID
 * confirms playing, times out, or is replaced by another track / cancelled.
 */
internal data class TransitionOutcome(
    val confirmed: Boolean = false,
    val replaced: Boolean = false,
    val timedOut: Boolean = false,
    val fromTrack: TrackInfo? = null,
)

internal class PendingTransitionTracker(
    private val windowMs: Long = RadioDirector.PENDING_CHANGE_WINDOW_MS,
) {
    var previous: TrackInfo? = null
        private set
    var pending: TrackInfo? = null
        private set
    private var pendingFrom: TrackInfo? = null
    private var pendingSinceMonoMs: Long = 0L

    fun reset() {
        previous = null
        clearPending()
    }

    fun clearPending() {
        pending = null
        pendingFrom = null
        pendingSinceMonoMs = 0L
    }

    fun step(
        track: TrackInfo?,
        nowMonoMs: Long,
    ): TransitionOutcome {
        val pend = pending
        if (track == null) {
            if (pend != null && nowMonoMs - pendingSinceMonoMs > windowMs) {
                clearPending()
                return TransitionOutcome(timedOut = true)
            }
            return TransitionOutcome()
        }
        if (pend != null) {
            return when {
                track.id == pend.id && track.isPlaying -> {
                    val from = pendingFrom ?: previous
                    clearPending()
                    previous = track
                    TransitionOutcome(confirmed = true, fromTrack = from)
                }
                track.id != pend.id -> {
                    val from = pendingFrom ?: previous
                    clearPending()
                    previous = track
                    TransitionOutcome(replaced = true, fromTrack = from)
                }
                nowMonoMs - pendingSinceMonoMs > windowMs -> {
                    clearPending()
                    previous = track
                    TransitionOutcome(timedOut = true)
                }
                else -> TransitionOutcome()
            }
        }
        val changed = DirectorReducer.changed(previous, track)
        return when {
            changed && previous != null && !track.isPlaying -> {
                pending = track
                pendingFrom = previous
                pendingSinceMonoMs = nowMonoMs
                TransitionOutcome()
            }
            changed -> {
                val from = previous
                previous = track
                TransitionOutcome(confirmed = from != null, fromTrack = from)
            }
            else -> {
                previous = track
                TransitionOutcome()
            }
        }
    }
}
