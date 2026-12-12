package com.cavefm.radio

import com.cavefm.brain.CallerEpisode
import com.cavefm.brain.CallerSeriesTracker
import com.cavefm.brain.DjMemoryEngine
import com.cavefm.brain.VoiceSecondsBudget
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings

data class EditorialPlan(
    val secondVoice: String? = null,
    val debate: Boolean = false,
    val episode: CallerEpisode? = null,
    val direction: String = "",
    val avoid: List<String> = emptyList(),
    val hint: String? = null,
    val note: String? = null,
)

/** Only commit continuity after the output succeeded and the database transaction finished. */
class StationContinuity(
    private val memory: DjMemoryEngine,
    private val callers: CallerSeriesTracker,
    private val debates: HourlyDebateScheduler,
    clock: TimeProvider,
) {
    val behavior = ListeningBehaviorTracker()
    val budget = VoiceSecondsBudget(clock)

    fun plan(
        segment: SegmentType,
        dj: DjPersona,
        previous: String?,
        roster: List<DjPersona>,
        settings: StationSettings,
    ): EditorialPlan {
        val handover = segment == SegmentType.SHIFT_HANDOVER
        val debate = segment == SegmentType.TRACK_BRIDGE && debates.isDue(settings.debateEnabled, handover, roster.size)
        val other =
            if (handover) {
                roster.find { it.name == previous }
            } else if (debate) {
                roster.find { it.name != dj.name }
            } else {
                null
            }
        val note = if (handover)memory.peekNote(dj.name) else null
        val pair = ShiftHandoverCoordinator.plan(other, dj, note)
        val episode = if (segment == SegmentType.CALLER_BIT)callers.nextEpisodeFor(dj.name) else null
        val direction =
            buildString {
                appendLine(MoodMacroReducer.overlayFor(settings.activeMoodPreset))
                if (episode != null) {
                    appendLine(
                        "Recurring caller ${episode.callerAlias}, ep ${episode.episodeNumber}. ${episode.premise} ${episode.reminder}",
                    )
                }
                if (pair.twoSpeaker) {
                    appendLine("DJ: is ${pair.incomingName}. CALLER: is co-host ${pair.outgoingName}. Use 2–4 short alternating lines.")
                    appendLine(
                        if (debate)"Debate one lighthearted music topic. Under 70 words." else "Outgoing host passes to incoming host.",
                    )
                }
            }
        return EditorialPlan(
            pair.outgoingVoice,
            debate,
            episode,
            direction,
            memory.activeAvoidMotifs(dj.name),
            behavior.promptHint(settings.allowSourceMetadataToAi),
            note,
        )
    }

    fun aired(
        cue: ArmedBreak,
        plan: EditorialPlan?,
    ) {
        budget.recordSpoken(cue.durationSec)
        if (cue.segmentType == SegmentType.OFFLINE_FALLBACK || cue.llmModel == "prebuilt")return
        memory.recordAiredBreak(cue.personaName, cue.transcript)
        if (plan?.note != null && memory.peekNote(cue.personaName) == plan.note)memory.consumeHandoverNoteFor(cue.personaName)
        if ("CALLER:" !in cue.transcript.uppercase())return
        if (plan?.debate == true)debates.markAired()
        plan?.episode?.let { callers.markEpisodeAired(cue.personaName, it.episodeNumber) }
    }
}
