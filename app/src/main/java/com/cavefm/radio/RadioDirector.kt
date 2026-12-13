package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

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

    suspend fun consume(id: Long)
}

/** Seam: broadcaster roster. */
interface PersonaSource {
    suspend fun all(): List<DjPersona>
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

/**
 * Look-Ahead Radio Director: polls Spotify, pre-generates breaks at the
 * configured progress ratio, arms them, and fires on the next track
 * transition. Any generation failure substitutes a random offline asset so
 * the station never goes dead air.
 */
class RadioDirector(
    private val music: MusicSource,
    private val personas: PersonaSource,
    private val context: ContextProvider,
    private val breaks: BreakFactory,
    private val fallbacks: FallbackSource,
    private val shoutouts: ShoutoutSource,
    private val logDao: BroadcastLogDao,
    private val player: com.cavefm.audio.playback.AudioPlayer,
    private val settingsRepo: SettingsRepository,
    private val clock: TimeProvider,
    private val scope: CoroutineScope,
    private val newBreakTarget: () -> Int = { 3 + Random.nextInt(2) },
) {
    private val _state = MutableStateFlow(DirectorState())
    val state: StateFlow<DirectorState> = _state.asStateFlow()

    private var clockState = FormatClockState()
    private var lastTrackId: String? = null
    private var lastPersonaName: String? = null
    private var manualSegment: FormatClockDecision? = null
    private var broadcasterOverride: String? = null
    private var loopJob: Job? = null
    private var preGenJob: Job? = null

    fun setMuted(muted: Boolean) = _state.update { it.copy(muted = muted) }

    /** Seeds the format-clock counters (tests, or future state restore). */
    fun seedFormatClock(state: FormatClockState) {
        clockState = state
    }

    fun setBroadcasterOverride(name: String?) {
        broadcasterOverride = name
    }

    /** Manual studio deck triggers: queued and picked up by the next poll. */
    fun forceBreak() {
        manualSegment = FormatClockDecision(SegmentType.TRACK_BRIDGE, false)
    }

    fun dropStinger() {
        manualSegment = FormatClockDecision(SegmentType.STINGER, false)
    }

    fun playSkit() {
        manualSegment = FormatClockDecision(SegmentType.PARODY_SKIT, false)
    }

    fun start() {
        if (loopJob?.isActive == true) return
        _state.update { it.copy(phase = DirectorPhase.MONITORING) }
        loopJob =
            scope.launch {
                while (true) {
                    pollOnce()
                    delay(settingsRepo.settings.value.formatClock.pollIntervalSec * 1000L)
                }
            }
    }

    fun stop() {
        loopJob?.cancel()
        preGenJob?.cancel()
        loopJob = null
        _state.update { it.copy(phase = DirectorPhase.STOPPED, armed = null) }
    }

    /** One deterministic poll cycle; the loop and the tests both call this. */
    suspend fun pollOnce() {
        val settings = settingsRepo.settings.value
        val track = runCatching { music.state() }.getOrNull()
        _state.update {
            it.copy(currentTrack = track, nextTrack = runCatching { music.nextInQueue() }.getOrNull())
        }
        val persona = resolvePersona(settings)
        _state.update { it.copy(activePersona = persona) }

        if (track != null && track.id != lastTrackId) {
            if (lastTrackId != null) clockState = FormatClock.onTrackPlayed(clockState)
            lastTrackId = track.id
            val armed = _state.value.armed
            if (armed != null && !_state.value.muted) {
                fireArmed(armed, settings)
                return
            }
        }

        if (persona != null && lastPersonaName != null && persona.name != lastPersonaName) {
            persona.assignedPlaylistUri?.let { uri -> runCatching { music.playContext(uri) } }
            manualSegment = FormatClockDecision(SegmentType.SHIFT_HANDOVER, false)
        }
        lastPersonaName = persona?.name

        manualSegment?.let { decision ->
            if (_state.value.phase != DirectorPhase.PRE_GENERATING && _state.value.phase != DirectorPhase.ON_AIR) {
                startPreGen(decision, track, settings, persona)
            }
            return
        }

        val armed = _state.value.armed
        if (armed == null &&
            _state.value.phase != DirectorPhase.PRE_GENERATING &&
            _state.value.phase != DirectorPhase.ON_AIR &&
            !_state.value.muted &&
            track != null &&
            track.isPlaying &&
            track.durationMs >= settings.formatClock.minTrackDurationSec * 1000L &&
            track.progressRatio >= settings.formatClock.pregenTriggerRatio
        ) {
            val newsElapsed = FormatClock.newsDue(clockState, settings.formatClock, clock.epochMillis())
            val newsAvailable = if (newsElapsed) context.freshHeadline() != null else false
            val decision =
                FormatClock.decide(
                    state = clockState,
                    config = settings.formatClock,
                    pendingShoutout = shoutouts.pending().isNotEmpty(),
                    shiftBoundaryCrossed = false,
                    newsElapsed = newsElapsed,
                    newsAvailable = newsAvailable,
                )
            if (decision != null) startPreGen(decision, track, settings, persona)
        }
    }

    private suspend fun startPreGen(
        decision: FormatClockDecision,
        track: TrackInfo?,
        settings: com.cavefm.domain.model.StationSettings,
        persona: DjPersona?,
    ) {
        manualSegment = null
        _state.update { it.copy(phase = DirectorPhase.PRE_GENERATING) }
        preGenJob =
            scope.launch {
                val shoutout = shoutouts.pending().firstOrNull()
                var newsTitle: String? = null
                val artifact =
                    runCatching {
                        val ctx =
                            context.snapshot(
                                segment = decision.segment,
                                shiftId = persona?.name?.lowercase() ?: "auto",
                                djName = persona?.name ?: "Cave FM",
                                prevTrack = track?.displayName,
                                nextTrack = null,
                                shoutout = shoutout?.let { "${it.sender}: ${it.message}" },
                                avoidHistory = avoidHistory(),
                            )
                        newsTitle = ctx.news
                        breaks.produce(
                            BreakRequest(
                                segment = decision.segment,
                                twoSpeaker = decision.twoSpeaker,
                                persona = persona ?: fallbackPersona(),
                                context = ctx,
                                settings = settings,
                            ),
                        )
                    }.getOrElse {
                        val fb =
                            runCatching { fallbacks.random() }.getOrNull()
                                ?: return@launch _state.update { s -> s.copy(phase = DirectorPhase.MONITORING) }
                        _state.update { it.copy(offlineFallbacks = it.offlineFallbacks + 1) }
                        fb
                    }
                val armed =
                    ArmedBreak(
                        armedForTrackId = track?.id ?: "",
                        segmentType = artifact.segmentType,
                        filePath = artifact.filePath,
                        transcript = artifact.transcript,
                        personaName = artifact.personaName,
                        llmModel = artifact.llmModel,
                        ttsModel = artifact.ttsModel,
                        llmKeyId = artifact.llmKeyId,
                        ttsKeyId = artifact.ttsKeyId,
                        llmMs = artifact.llmMs,
                        ttsMs = artifact.ttsMs,
                        dspMs = artifact.dspMs,
                        durationSec = artifact.durationSec,
                        shoutoutId = if (decision.segment == SegmentType.LISTENER_SHOUTOUT) shoutout?.id else null,
                        newsTitle = newsTitle,
                    )
                _state.update { it.copy(phase = DirectorPhase.ARMED, armed = armed) }
            }
    }

    private suspend fun fireArmed(
        armed: ArmedBreak,
        settings: com.cavefm.domain.model.StationSettings,
    ) {
        _state.update { it.copy(phase = DirectorPhase.ON_AIR, armed = null) }
        val wav = runCatching { WavCodec.decode(File(armed.filePath).readBytes()) }.getOrNull()
        if (wav != null) {
            val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
            runCatching { player.play(pcm, wav.sampleRate) }
        }
        logDao.insert(
            BroadcastLogEntity(
                createdAtEpochMs = clock.epochMillis(),
                shiftId = armed.personaName.lowercase(),
                personaName = armed.personaName,
                segmentType = armed.segmentType.name,
                prevTrack = _state.value.currentTrack?.displayName,
                nextTrack = null,
                transcript = armed.transcript,
                avoidSummary = null,
                llmModel = armed.llmModel,
                llmKeyId = armed.llmKeyId,
                ttsModel = armed.ttsModel,
                ttsKeyId = armed.ttsKeyId,
                llmMs = armed.llmMs,
                ttsMs = armed.ttsMs,
                dspMs = armed.dspMs,
                durationSec = armed.durationSec,
                audioFilePath = armed.filePath,
            ),
        )
        armed.shoutoutId?.let { shoutouts.consume(it) }
        armed.newsTitle?.let { context.markHeadlineUsed(it) }
        clockState = FormatClock.onSegmentAired(clockState, armed.segmentType, newBreakTarget)
        _state.update { it.copy(phase = DirectorPhase.MONITORING, lastQuote = armed.transcript) }
    }

    private suspend fun avoidHistory(): List<AvoidEntry> {
        val recent = runCatching { logDao.recent(10).first() }.getOrDefault(emptyList())
        return recent.map { row ->
            val words =
                row.transcript
                    .trim()
                    .split(Regex("\\s+"))
                    .filter { it.isNotBlank() }
                    .take(7)
            AvoidEntry(
                timeLabel =
                    java.time.Instant
                        .ofEpochMilli(row.createdAtEpochMs)
                        .atZone(java.time.ZoneId.of(settingsRepo.settings.value.timezone))
                        .format(
                            java.time.format.DateTimeFormatter
                                .ofPattern("HH:mm"),
                        ),
                firstWords = words.joinToString(" "),
                topic = row.segmentType.lowercase(),
            )
        }
    }

    private suspend fun resolvePersona(settings: com.cavefm.domain.model.StationSettings): DjPersona? {
        val all = runCatching { personas.all() }.getOrDefault(emptyList()).filter { it.enabled }
        if (all.isEmpty()) return null
        broadcasterOverride?.let { name -> all.firstOrNull { it.name == name }?.let { return it } }
        val hour = clock.now(java.time.ZoneId.of(settings.timezone)).hour
        return all.firstOrNull { it.isActiveAt(hour) } ?: all.firstOrNull { it.isDefault } ?: all.first()
    }

    private fun fallbackPersona(): DjPersona = DjPersona(name = "Cave FM", subtitle = "Automated")
}
