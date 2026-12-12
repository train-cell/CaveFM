package com.cavefm.radio

import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.SegmentType

/** Mutable counters the Format Clock keeps between aired segments. */
@kotlinx.serialization.Serializable
data class FormatClockState(
    val tracksSinceSkit: Int = 0,
    val tracksSinceDjBreak: Int = 0,
    val tracksSinceStinger: Int = 0,
    val nextDjBreakTarget: Int = 3,
    val liveBreaksAired: Int = 0,
    val lastNewsBulletinEpochMs: Long = 0,
    val lastShiftHandoverHour: Int = -1,
)

/** One scheduled segment plus its speaker configuration. */
data class FormatClockDecision(
    val segment: SegmentType,
    val twoSpeaker: Boolean,
    val plan: EditorialPlan? = null,
)

/**
 * Pure deterministic decision engine. Priority is strict and testable:
 * SHOUTOUT > SHIFT_HANDOVER > NEWS > SKIT > DJ_BREAK (CALLER_BIT every 4th
 * live break) > STINGER. No clock, no IO, no randomness inside [decide];
 * the randomized 3..4 break target is injected via [newBreakTarget].
 */
object FormatClock {
    fun decide(
        state: FormatClockState,
        config: FormatClockConfig,
        pendingShoutout: Boolean,
        shiftBoundaryCrossed: Boolean,
        newsElapsed: Boolean,
        newsAvailable: Boolean,
    ): FormatClockDecision? {
        if (pendingShoutout) return FormatClockDecision(SegmentType.LISTENER_SHOUTOUT, twoSpeaker = false)
        if (shiftBoundaryCrossed) return FormatClockDecision(SegmentType.SHIFT_HANDOVER, twoSpeaker = false)
        if (newsElapsed && newsAvailable) return FormatClockDecision(SegmentType.NEWS_BULLETIN, twoSpeaker = false)
        if (state.tracksSinceSkit >= config.skitEveryNTracks) {
            return FormatClockDecision(SegmentType.PARODY_SKIT, twoSpeaker = false)
        }
        if (state.tracksSinceDjBreak >= state.nextDjBreakTarget) {
            val liveSlot = state.liveBreaksAired + 1
            return if (liveSlot % config.multiSpeakerEveryNBreaks == 0) {
                FormatClockDecision(SegmentType.CALLER_BIT, twoSpeaker = true)
            } else if (liveSlot % 3 == 0) {
                FormatClockDecision(SegmentType.TIME_WEATHER, twoSpeaker = false)
            } else {
                FormatClockDecision(SegmentType.TRACK_BRIDGE, twoSpeaker = false)
            }
        }
        if (state.tracksSinceStinger >= config.stingerEveryNTracks) {
            return FormatClockDecision(SegmentType.STINGER, twoSpeaker = false)
        }
        return null
    }

    /** A track finished: every per-track counter advances. */
    fun onTrackPlayed(state: FormatClockState): FormatClockState =
        state.copy(
            tracksSinceSkit = state.tracksSinceSkit + 1,
            tracksSinceDjBreak = state.tracksSinceDjBreak + 1,
            tracksSinceStinger = state.tracksSinceStinger + 1,
        )

    /** A segment aired: reset its counter, roll the next randomized target. */
    fun onSegmentAired(
        state: FormatClockState,
        segment: SegmentType,
        nowEpochMs: Long = 0L,
        newBreakTarget: () -> Int,
    ): FormatClockState =
        when (segment) {
            SegmentType.PARODY_SKIT -> state.copy(tracksSinceSkit = 0)
            SegmentType.STINGER -> state.copy(tracksSinceStinger = 0)
            SegmentType.NEWS_BULLETIN ->
                state.copy(
                    tracksSinceDjBreak = 0,
                    nextDjBreakTarget = newBreakTarget(),
                    liveBreaksAired = state.liveBreaksAired + 1,
                    lastNewsBulletinEpochMs = nowEpochMs,
                )
            SegmentType.TRACK_BRIDGE, SegmentType.CALLER_BIT, SegmentType.TIME_WEATHER,
            SegmentType.LISTENER_SHOUTOUT, SegmentType.SHIFT_HANDOVER,
            ->
                state.copy(
                    tracksSinceDjBreak = 0,
                    nextDjBreakTarget = newBreakTarget(),
                    liveBreaksAired = state.liveBreaksAired + 1,
                )
            SegmentType.OFFLINE_FALLBACK ->
                state.copy(
                    tracksSinceDjBreak = 0,
                    nextDjBreakTarget = newBreakTarget(),
                )
        }

    fun newsDue(
        state: FormatClockState,
        config: FormatClockConfig,
        nowEpochMs: Long,
    ): Boolean = nowEpochMs - state.lastNewsBulletinEpochMs >= config.newsBulletinIntervalMin * 60_000L
}
