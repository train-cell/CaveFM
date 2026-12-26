package com.cavefm.radio

import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo

enum class MusicSourceType { SPOTIFY, DEMO, LOCAL_FOLDER, MEDIA_SESSION, ICY_STREAM }

data class SourceCapabilities(
    val canBrowsePlaylists: Boolean = true,
    val canControlPlayback: Boolean = true,
    val canQueue: Boolean = true,
    val allowsAiMetadata: Boolean = true,
    val hasKnownDuration: Boolean = true,
)

/** Seam: everything the Director needs from any pluggable music source. */
interface MusicSource {
    val type: MusicSourceType get() = MusicSourceType.SPOTIFY
    val capabilities: SourceCapabilities get() = SourceCapabilities()

    suspend fun state(): TrackInfo?

    suspend fun nextInQueue(): TrackInfo?

    suspend fun playContext(uri: String?): Boolean

    fun close() {}
}

/** Seam: live context (clock/weather/news) for one segment. */
interface ContextProvider {
    suspend fun snapshot(
        segment: SegmentType,
        shiftId: String,
        djName: String,
        prevTrack: String?,
        nextTrack: String?,
        shoutout: String?,
        avoidHistory: List<AvoidEntry>,
    ): BroadcastContext

    suspend fun freshHeadline(): String?

    suspend fun markHeadlineUsed(title: String)
}

/** One mastered break ready to air. */
data class BreakArtifact(
    val filePath: String,
    val transcript: String,
    val segmentType: SegmentType,
    val personaName: String,
    val durationSec: Float,
    val llmModel: String,
    val llmKeyId: String,
    val ttsModel: String,
    val ttsKeyId: String,
    val llmMs: Long,
    val ttsMs: Long,
    val dspMs: Long,
    val avoidSummary: String? = null,
)

/** Seam: script -> TTS -> DSP -> mastered .wav for one segment. */
interface BreakFactory {
    suspend fun produce(request: BreakRequest): BreakArtifact
}

data class BreakRequest(
    val segment: SegmentType,
    val twoSpeaker: Boolean,
    val persona: DjPersona,
    val context: BroadcastContext,
    val settings: com.cavefm.domain.model.StationSettings,
    val breakId: String = "",
    val secondVoice: String? = null,
    val metadataAllowedAtStart: Boolean = true,
    val privacyRecheck: () -> Boolean = { metadataAllowedAtStart },
)

/** Seam: random pre-rendered offline clip used when generation fails. */
interface FallbackSource {
    suspend fun random(): BreakArtifact?
}

/** Seam: shoutout queue. */
interface ShoutoutSource {
    suspend fun pending(): List<ShoutoutItem>

    /** Inserts and returns the new queue row id (0 when the fake cannot assign one). */
    suspend fun insert(item: ShoutoutItem): Long

    /** Removes a not-yet-consumed queue row (R03 undo). */
    suspend fun undo(id: Long)

    suspend fun consume(id: Long)

    /** FIX-22: record a retryable delivery failure on an unconsumed shoutout. */
    suspend fun recordFailure(
        id: Long,
        reason: String,
    ) {}
}

/** Seam: broadcaster roster. */
interface PersonaSource {
    suspend fun all(): List<DjPersona>
}

/** Seam: telemetry recording for the director pipeline. */
interface TelemetrySink {
    fun recordStage(
        id: String,
        stage: PipelineStage,
        model: String?,
        ms: Long,
    ) {}

    fun recordAttempt(event: com.cavefm.data.db.BreakEvent) {}

    fun recordAudio(
        quality: com.cavefm.audio.dsp.ProgramQuality,
        underruns: Int?,
    ) {}

    fun recordFailure(reason: String) {}

    fun pregenBudgetMs(): Long? = null

    /** FIX-20: record poll latency scoped to the active music source. */
    fun recordSourcePoll(
        source: MusicSourceType,
        ms: Long,
    ) {
        if (source == MusicSourceType.SPOTIFY) recordSpotifyPoll(ms)
    }

    fun recordSpotifyPoll(ms: Long)

    fun recordTotalPregen(ms: Long)

    /** FIX-10: record automatic vs manual pregen duration separately. */
    fun recordTotalPregen(
        ms: Long,
        automatic: Boolean,
    ) = recordTotalPregen(ms)

    fun recordBreakAired(segmentType: String)

    fun recordPregenHit()

    fun recordPregenMissedDeadline()

    fun recordOfflineFallback()

    /** FIX-13: fallback clip that actually reached the output. */
    fun recordOfflineFallbackAired() {}

    /** FIX-13: fallback clip prepared but cancelled before airing, per cause. */
    fun recordOfflineFallbackCancelled(reason: String = "cancelled") {}

    /** NEW-20: record a decision timeline event (including pre-breakId rejections). */
    fun recordDecision(decision: com.cavefm.data.db.BreakDecisionEntity) {}

    fun recordLlm(ms: Long)

    fun recordTts(ms: Long)

    fun recordDsp(ms: Long)

    fun recordScriptRepair()
}

/** Live observability state for the UI and the service notification. */
data class DirectorState(
    val phase: DirectorPhase = DirectorPhase.STOPPED,
    val currentTrack: TrackInfo? = null,
    val nextTrack: TrackInfo? = null,
    val armed: ArmedBreak? = null,
    val activePersona: DjPersona? = null,
    val lastQuote: String? = null,
    val muted: Boolean = false,
    val offlineFallbacks: Int = 0,
    val speaking: ArmedBreak? = null,
    val lastFailure: String? = null,
    val outputLost: Boolean = false,
)
