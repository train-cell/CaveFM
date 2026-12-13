package com.cavefm.radio

import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo

/** Seam: everything the Director needs from Spotify. */
interface MusicSource {
    suspend fun state(): TrackInfo?

    suspend fun nextInQueue(): TrackInfo?

    suspend fun playContext(uri: String?): Boolean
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
)

/** Seam: random pre-rendered offline clip used when generation fails. */
interface FallbackSource {
    suspend fun random(): BreakArtifact?
}

/** Seam: shoutout queue. */
interface ShoutoutSource {
    suspend fun pending(): List<ShoutoutItem>

    suspend fun insert(item: ShoutoutItem)

    suspend fun consume(id: Long)
}

/** Seam: broadcaster roster. */
interface PersonaSource {
    suspend fun all(): List<DjPersona>
}

/** Seam: telemetry recording for the director pipeline. */
interface TelemetrySink {
    fun recordSpotifyPoll(ms: Long)

    fun recordTotalPregen(ms: Long)

    fun recordBreakAired(segmentType: String)

    fun recordPregenHit()

    fun recordPregenMissedDeadline()

    fun recordOfflineFallback()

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
)
