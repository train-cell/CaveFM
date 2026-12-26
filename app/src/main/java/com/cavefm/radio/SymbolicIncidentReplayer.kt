package com.cavefm.radio

import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.TrackInfo

/**
 * NEW-20: Deterministic zero-PII symbolic replay summary built from a recorded
 * [BreakDecisionEntity], sharing [DirectorReducer] rules with the live engine.
 */
object SymbolicIncidentReplayer {
    data class ReplaySummary(
        val fixtureJson: String,
        val predictedOutcome: String,
        val explanation: String,
    )

    fun replay(decision: BreakDecisionEntity): ReplaySummary {
        val reason = decision.reason.lowercase()
        val source = decision.source
        val outputLost = decision.outputState == "lost" || "output" in reason || "route" in reason
        val quiet = "quiet" in reason || "muted" in reason || "music_only" in reason
        val stopped = decision.phase == DirectorPhase.STOPPED.name || "stop" in reason
        val unknownDuration = source == MusicSourceType.ICY_STREAM.name
        val sampleTrack =
            TrackInfo("sym_1", "", "", durationMs = if (unknownDuration) 0L else 200_000L, progressMs = 170_000L, isPlaying = !stopped)
        val reducerDue =
            DirectorReducer.due(
                sampleTrack,
                FormatClockConfig(),
                null,
                if (unknownDuration) DirectorReducer.UNKNOWN_DURATION_BREAK_MS else null,
            )
        val cmd =
            when {
                stopped -> "STOP"
                quiet -> "MUTE"
                outputLost -> "OUTPUT_LOST"
                else -> "TRACK"
            }
        val fixture =
            """{"name":"incident_${decision.decisionId.take(12)}","source":"$source",""" +
                """"events":[{"tMs":0,"cmd":"$cmd","trackId":"sym_1","isPlaying":${!stopped}}]}"""
        val predicted =
            when {
                stopped -> "STOPPED (no break)"
                outputLost -> "BLOCKED (output lost)"
                quiet -> "SUPPRESSED (quiet/muted)"
                "budget" in reason -> "DEFERRED (voice budget)"
                "queue_changed" in reason -> "CANCELLED (queue changed)"
                "privacy" in reason -> "CANCELLED (privacy revoked)"
                "offline" in reason -> "LOCAL_ONLY (strict offline)"
                reducerDue -> "ELIGIBLE (render/fallback)"
                else -> "WAIT (not due)"
            }
        val explain =
            "Symbolic replay · source=$source · due=$reducerDue · original=${decision.outcome}/${decision.reason} → $predicted"
        return ReplaySummary(fixture, predicted, explain)
    }
}
