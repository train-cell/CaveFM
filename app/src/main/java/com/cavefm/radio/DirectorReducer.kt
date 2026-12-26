package com.cavefm.radio

import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo

/** Pure decisions shared by the live loop and the rehearsal console. */
object DirectorReducer {
    fun changed(
        previous: TrackInfo?,
        current: TrackInfo?,
    ): Boolean {
        current ?: return false
        if (previous?.id != current.id) return true
        return previous.progressRatio > 0.85f && current.progressMs < 10_000 && current.progressMs < previous.progressMs
    }

    fun eligibleMessage(
        items: List<ShoutoutItem>,
        next: TrackInfo?,
        // NEW-14: optional air window; null now = no clock available, window ignored.
        nowMs: Long? = null,
    ): ShoutoutItem? =
        items.firstOrNull { !it.consumed && matches(it.requestedTrackUri, next) && inWindow(it, nowMs) }

    /** NEW-14: [start, end) window check in station-zone epoch millis. */
    fun inWindow(
        item: ShoutoutItem,
        nowMs: Long?,
    ): Boolean {
        if (nowMs == null) return true
        val s = item.windowStartMs
        val e = item.windowEndMs
        if (s != null && nowMs < s) return false
        if (e != null && nowMs >= e) return false
        return true
    }

    fun matches(
        uri: String?,
        track: TrackInfo?,
    ): Boolean = uri == null || (track != null && (uri == track.id || uri == "spotify:track:" + track.id))

    fun canFire(
        cue: ArmedBreak,
        previous: TrackInfo?,
        current: TrackInfo?,
    ): Boolean = cue.armedForTrackId == previous?.id && current?.isPlaying == true && matches(cue.targetUri, current)

    /** Outro talkover (`UPG-03`): fires once when <=10s remain on an active track and target matches. */
    fun shouldFireOutro(
        cue: ArmedBreak,
        current: TrackInfo?,
        nextTrack: TrackInfo?,
        enabled: Boolean,
        outroWindowMs: Long = 10_000L,
    ): Boolean {
        if (!enabled || current == null || !current.isPlaying) return false
        if (cue.armedForTrackId != current.id) return false
        if (current.durationMs <= outroWindowMs) return false
        val remaining = current.durationMs - current.progressMs
        if (remaining > outroWindowMs || remaining < 0L) return false
        return matches(cue.targetUri, nextTrack)
    }

    fun due(
        track: TrackInfo?,
        config: FormatClockConfig,
        p95Ms: Long?,
        // FIX-16: unknown-duration streams (ICY) use a time schedule with confirmed
        // playback instead of the minimum-duration rule that excludes them forever.
        unknownDurationPlayingForMs: Long? = null,
    ): Boolean {
        if (track?.isPlaying != true) return false
        if (track.durationMs <= 0L) {
            return unknownDurationPlayingForMs != null &&
                unknownDurationPlayingForMs >= UNKNOWN_DURATION_BREAK_MS
        }
        if (track.durationMs < config.minTrackDurationSec * 1000L) return false
        val budget =
            if (config.adaptiveDeadline && p95Ms != null) {
                maxOf(25_000L, (p95Ms * 1.8).toLong()).coerceAtMost(track.durationMs)
            } else {
                return track.progressRatio >= config.pregenTriggerRatio
            }
        return track.durationMs - track.progressMs <= budget
    }

    /** FIX-16: confirmed-playback interval before an unknown-duration stream may break. */
    const val UNKNOWN_DURATION_BREAK_MS = 5 * 60_000L
}
