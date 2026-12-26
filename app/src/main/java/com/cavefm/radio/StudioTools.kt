package com.cavefm.radio

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.brain.TtsAudio
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.SegmentType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

data class RehearsalSlot(
    val minuteOffset: Int,
    val trackIndex: Int,
    val djName: String,
    val segment: SegmentType,
    val twoSpeaker: Boolean,
    val explanation: String,
)

/**
 * Pure Next-Hour Rehearsal Simulator (`A10`): runs the exact production [FormatClock]
 * over a copied state with a seeded [Random] and fake clock, producing deterministic
 * explanations with ZERO API calls and ZERO database writes.
 */
object HourRehearsalSimulator {
    fun simulateHour(
        startHour: Int,
        trackDurationsSec: List<Int>,
        personas: List<DjPersona>,
        config: FormatClockConfig,
        initialState: FormatClockState = FormatClockState(),
        pendingShoutouts: Int = 0,
        seed: Long = 1088L,
        columnConfigs: List<ColumnConfig> = emptyList(),
        activeShowName: String? = null,
    ): List<RehearsalSlot> {
        if (trackDurationsSec.isEmpty()) return emptyList()
        val rng = Random(seed)
        var clockState = initialState
        var columnState = ColumnState()
        val activeColumns = ColumnScheduler.activeTemplates(columnConfigs, activeShowName)
        var elapsedSec = 0
        var remainingShoutouts = pendingShoutouts
        var prevDj: String? = null
        val slots = mutableListOf<RehearsalSlot>()

        trackDurationsSec.forEachIndexed { idx, dur ->
            if (elapsedSec >= 3600) return slots
            val curHour = (startHour + elapsedSec / 3600) % 24
            val activeDj =
                personas.firstOrNull { it.enabled && it.isActiveAt(curHour) }
                    ?: personas.firstOrNull { it.enabled && it.isDefault }
                    ?: personas.firstOrNull()
                    ?: DjPersona(name = "Cave FM")
            val handover = prevDj != null && prevDj != activeDj.name
            prevDj = activeDj.name

            val nowMs = elapsedSec * 1000L
            clockState = FormatClock.onTrackPlayed(clockState)
            columnState = ColumnScheduler.onTrack(columnState)
            val newsDue = FormatClock.newsDue(clockState, config, nowMs)
            val hasShoutout = remainingShoutouts > 0
            val dueColumn =
                if (!handover && !hasShoutout && !newsDue) {
                    activeColumns.firstOrNull { ColumnScheduler.due(columnState, it, false) }
                } else {
                    null
                }
            val decision =
                when {
                    handover -> FormatClockDecision(SegmentType.SHIFT_HANDOVER, twoSpeaker = true)
                    dueColumn != null -> FormatClockDecision(SegmentType.TRACK_BRIDGE, twoSpeaker = false)
                    else -> FormatClock.decide(clockState, config, hasShoutout, false, newsDue, newsDue)
                }
            if (decision != null) {
                if (decision.segment == SegmentType.LISTENER_SHOUTOUT) remainingShoutouts--
                val why =
                    if (dueColumn != null) {
                        val topic = ColumnScheduler.topicFor(columnState, dueColumn, ColumnScheduler.topicsFor(dueColumn.id), seed)
                        columnState = ColumnScheduler.onAired(columnState, topic)
                        "Column «${dueColumn.title}» · ${topic ?: "general"}"
                    } else {
                        when (decision.segment) {
                            SegmentType.SHIFT_HANDOVER -> "Shift handover into ${activeDj.name} at ${"%02d".format(curHour)}:00"
                            SegmentType.LISTENER_SHOUTOUT -> "Listener shoutout queued (priority #1)"
                            SegmentType.PARODY_SKIT -> "Skit cadence hit (every ${config.skitEveryNTracks} tracks)"
                            SegmentType.NEWS_BULLETIN -> "News interval reached (${config.newsBulletinIntervalMin}m)"
                            SegmentType.CALLER_BIT -> "Two-speaker caller bit cadence"
                            SegmentType.STINGER -> "Stinger cadence (every ${config.stingerEveryNTracks} tracks)"
                            else -> "Scheduled DJ break (${config.djBreakMinTracks}–${config.djBreakMaxTracks} tracks)"
                        }
                    }
                slots += RehearsalSlot(elapsedSec / 60, idx + 1, activeDj.name, decision.segment, decision.twoSpeaker, why)
                clockState =
                    FormatClock.onSegmentAired(clockState, decision.segment, nowMs) {
                        rng.nextInt(config.djBreakMinTracks, config.djBreakMaxTracks + 1)
                    }
            }
            elapsedSec += dur.coerceAtLeast(30)
        }
        return slots
    }
}

/**
 * A/B Audition Cache (`A11`): reuses the same dry PCM per `(script, voiceName)` so
 * switching FX presets compares ONLY DSP processing with ZERO extra TTS calls.
 */
class AbAuditionCache(
    private val ttsSynthesizer: suspend (script: String, voiceName: String) -> TtsAudio,
) {
    private val mutex = Mutex()
    private val dryCache = mutableMapOf<Pair<String, String>, TtsAudio>()
    var ttsCallCount: Int = 0
        private set

    suspend fun renderPreset(
        script: String,
        voiceName: String,
        preset: FxPreset,
    ): TtsAudio {
        val key = script.trim() to voiceName
        val dry =
            mutex.withLock {
                dryCache[key] ?: ttsSynthesizer(script, voiceName).also {
                    ttsCallCount++
                    dryCache[key] = it
                }
            }
        val mastered = BroadcastDspChain.process(dry.samples.copyOf(), dry.sampleRate, preset)
        return TtsAudio(mastered, dry.sampleRate)
    }

    fun clear() {
        dryCache.clear()
    }
}

/**
 * Draft Persona Gate (`A12`): freezes the active DJ snapshot while a cue is
 * armed/playing and applies saved edits cleanly on the very next cycle.
 */
class DraftPersonaGate(
    initial: DjPersona,
) {
    private val lock = Any()
    var active: DjPersona = initial
        private set
    var pendingDraft: DjPersona? = null
        private set

    fun stageDraft(
        draft: DjPersona,
        cueActive: Boolean,
    ) = synchronized(lock) {
        if (cueActive) {
            pendingDraft = draft
        } else {
            active = draft
            pendingDraft = null
        }
    }

    fun onCycleBoundary(): DjPersona =
        synchronized(lock) {
            pendingDraft?.let {
                active = it
                pendingDraft = null
            }
            active
        }
}

enum class PipelineStage { IDLE, SCRIPT, VOICE, DSP, PLAY, DONE, FAILED }

/** Live 4-step pipeline stepper state (`UI-08`) fenced by `breakId`. */
data class PipelineStepperState(
    val breakId: String = "",
    val stage: PipelineStage = PipelineStage.IDLE,
    val scriptModel: String? = null,
    val scriptMs: Long? = null,
    val voiceModel: String? = null,
    val voiceMs: Long? = null,
    val dspMs: Long? = null,
    val isPrebuilt: Boolean = false,
    val errorReason: String? = null,
    val ready: Boolean = false,
) {
    fun advanceIfCurrent(
        incomingId: String,
        transform: (PipelineStepperState) -> PipelineStepperState,
    ): PipelineStepperState = if (incomingId == breakId || breakId.isBlank()) transform(this) else this
}

/** Full Gemini voice character descriptions (`UI-07`) so voices never truncate to 4 chars. */
val GEMINI_VOICE_CATALOG: List<Pair<String, String>> =
    listOf(
        "Charon" to "Deep Deadpan Baritone",
        "Fenrir" to "Gritty Restless Pirate",
        "Puck" to "Quick Playful Tenor",
        "Orus" to "Crisp Dry Broadcaster",
        "Enceladus" to "Husky Late-Night Whisper",
        "Aoede" to "Cool Smooth Mezzosoprano",
        "Kore" to "Velvet Nocturnal Host",
        "Leda" to "Minimalist Studio Alto",
        "Zephyr" to "Breezy Conversational Host",
    )
