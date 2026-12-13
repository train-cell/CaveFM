package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId
import kotlin.random.Random

/**
 * Look-Ahead Radio Director: polls Spotify (with idle backoff), pre-generates
 * breaks once at >=65% progress, arms them, and fires on the next track
 * transition. Any generation failure substitutes an offline asset.
 */
class RadioDirector(
    private val music: MusicSource,
    private val personas: PersonaSource,
    private val context: ContextProvider,
    private val breaks: BreakFactory,
    private val fallbacks: FallbackSource,
    private val shoutouts: ShoutoutSource,
    private val logDao: BroadcastLogDao,
    private val player: AudioPlayer,
    private val settingsRepo: SettingsRepository,
    private val clock: TimeProvider,
    private val scope: CoroutineScope,
    private val newBreakTarget: () -> Int = { 3 + Random.nextInt(2) },
    private val telemetry: TelemetrySink? = null,
    private val breaksCacheDir: File? = null,
) {
    private val _state = MutableStateFlow(DirectorState())
    val state: StateFlow<DirectorState> = _state.asStateFlow()

    private var clockState = FormatClockState()
    private var lastTrackId: String? = null
    private var lastProgressMs: Long = 0L
    private var lastPregenTrackId: String? = null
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
                    val baseSec =
                        settingsRepo.settings.value.formatClock.pollIntervalSec
                            .coerceAtLeast(1)
                    val isPlaying = _state.value.currentTrack?.isPlaying == true
                    val sleepSec = if (isPlaying) baseSec else maxOf(baseSec, IDLE_POLL_SEC)
                    delay(sleepSec * 1000L)
                }
            }
    }

    fun stop() {
        loopJob?.cancel()
        preGenJob?.cancel()
        loopJob = null
        player.stopActive()
        _state.update { it.copy(phase = DirectorPhase.STOPPED, armed = null) }
    }

    /** One deterministic poll cycle; the loop and the tests both call this. */
    suspend fun pollOnce() {
        val settings = settingsRepo.settings.value
        val pollStart = clock.epochMillis()
        val track = runCatching { music.state() }.getOrNull()
        telemetry?.recordSpotifyPoll(clock.epochMillis() - pollStart)

        val trackChanged = track != null && track.id != lastTrackId
        if (track != null &&
            track.id == lastTrackId &&
            track.durationMs > 0 &&
            track.progressMs < 10_000L &&
            lastProgressMs > (track.durationMs * 0.85).toLong()
        ) {
            lastPregenTrackId = null
        }
        lastProgressMs = track?.progressMs ?: 0L

        val nextQueued =
            if (trackChanged || _state.value.nextTrack == null) {
                runCatching { music.nextInQueue() }.getOrNull()
            } else {
                _state.value.nextTrack
            }
        val persona = resolvePersona(settings)
        _state.update { it.copy(currentTrack = track, nextTrack = nextQueued, activePersona = persona) }

        if (track != null && trackChanged) {
            if (lastTrackId != null) clockState = FormatClock.onTrackPlayed(clockState)
            lastTrackId = track.id
            lastPregenTrackId = null
            val armed = _state.value.armed
            if (armed != null && !_state.value.muted) {
                fireArmed(armed, settings, newTrackName = track.displayName)
                return
            }
            if (armed == null && _state.value.phase == DirectorPhase.PRE_GENERATING) {
                telemetry?.recordPregenMissedDeadline()
            }
        }

        if (persona != null && lastPersonaName != null && persona.name != lastPersonaName) {
            persona.assignedPlaylistUri?.let { uri -> runCatching { music.playContext(uri) } }
            manualSegment = FormatClockDecision(SegmentType.SHIFT_HANDOVER, false)
        }
        lastPersonaName = persona?.name

        manualSegment?.let { decision ->
            if (_state.value.phase != DirectorPhase.PRE_GENERATING && _state.value.phase != DirectorPhase.ON_AIR) {
                startPreGen(decision, track, nextQueued, settings, persona)
            }
            return
        }

        if (canStartLookAhead(track, settings)) {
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
            if (decision != null && track != null) {
                lastPregenTrackId = track.id
                val freshNext = runCatching { music.nextInQueue() }.getOrNull() ?: nextQueued
                _state.update { it.copy(nextTrack = freshNext) }
                startPreGen(decision, track, freshNext, settings, persona)
            }
        }
    }

    private fun canStartLookAhead(
        track: TrackInfo?,
        settings: StationSettings,
    ): Boolean =
        _state.value.armed == null &&
            _state.value.phase != DirectorPhase.PRE_GENERATING &&
            _state.value.phase != DirectorPhase.ON_AIR &&
            !_state.value.muted &&
            track != null &&
            track.isPlaying &&
            track.id != lastPregenTrackId &&
            track.durationMs >= settings.formatClock.minTrackDurationSec * 1000L &&
            track.progressRatio >= settings.formatClock.pregenTriggerRatio

    private suspend fun startPreGen(
        decision: FormatClockDecision,
        track: TrackInfo?,
        nextTrack: TrackInfo?,
        settings: StationSettings,
        persona: DjPersona?,
    ) {
        manualSegment = null
        _state.update { it.copy(phase = DirectorPhase.PRE_GENERATING) }
        preGenJob =
            scope.launch {
                val shoutout = shoutouts.pending().firstOrNull()
                var newsTitle: String? = null
                val pregenStart = clock.epochMillis()
                val artifact =
                    runCatching {
                        val history =
                            BroadcastHistoryHelper.recentAvoidHistory(
                                logDao,
                                settings.formatClock.antiRepetitionHistory,
                                settings.timezone,
                            )
                        val ctx =
                            context.snapshot(
                                segment = decision.segment,
                                shiftId = persona?.name?.lowercase() ?: "auto",
                                djName = persona?.name ?: "Cave FM",
                                prevTrack = track?.displayName,
                                nextTrack = nextTrack?.displayName,
                                shoutout = shoutout?.let { "${it.sender}: ${it.message}" },
                                avoidHistory = history,
                            )
                        newsTitle = ctx.news
                        breaks.produce(BreakRequest(decision.segment, decision.twoSpeaker, persona ?: fallbackPersona(), ctx, settings))
                    }.getOrElse {
                        val fb =
                            runCatching { fallbacks.random() }.getOrNull()
                                ?: return@launch _state.update { s -> s.copy(phase = DirectorPhase.MONITORING) }
                        _state.update { it.copy(offlineFallbacks = it.offlineFallbacks + 1) }
                        telemetry?.recordOfflineFallback()
                        fb
                    }
                telemetry?.recordTotalPregen(clock.epochMillis() - pregenStart)
                val armed =
                    BroadcastHistoryHelper.toArmedBreak(
                        artifact = artifact,
                        track = track,
                        shoutoutId = if (decision.segment == SegmentType.LISTENER_SHOUTOUT) shoutout?.id else null,
                        newsTitle = newsTitle,
                    )
                _state.update { it.copy(phase = DirectorPhase.ARMED, armed = armed) }
                telemetry?.recordPregenHit()
            }
    }

    private suspend fun fireArmed(
        armed: ArmedBreak,
        settings: StationSettings,
        newTrackName: String?,
    ) {
        _state.update { it.copy(phase = DirectorPhase.ON_AIR, armed = null) }
        val wav = runCatching { WavCodec.decode(File(armed.filePath).readBytes()) }.getOrNull()
        if (wav != null) {
            val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
            runCatching { player.play(pcm, wav.sampleRate, requiresPause = armed.segmentType == SegmentType.PARODY_SKIT) }
        }
        val now = clock.epochMillis()
        logDao.insert(BroadcastHistoryHelper.toLogEntity(armed, now, newTrackName))
        armed.shoutoutId?.let { shoutouts.consume(it) }
        armed.newsTitle?.let { context.markHeadlineUsed(it) }
        telemetry?.recordBreakAired(armed.segmentType.name)
        clockState = FormatClock.onSegmentAired(clockState, armed.segmentType, now, newBreakTarget)
        breaksCacheDir?.let { CachePruner.prune(it, settings.audio.cacheMaxFiles, settings.audio.cacheMaxAgeHours, now) }
        runCatching { logDao.pruneOlderThan(now - RETENTION_30_DAYS_MS) }
        _state.update { it.copy(phase = DirectorPhase.MONITORING, lastQuote = armed.transcript) }
    }

    private suspend fun resolvePersona(settings: StationSettings): DjPersona? {
        val all = runCatching { personas.all() }.getOrDefault(emptyList()).filter { it.enabled }
        if (all.isEmpty()) return null
        broadcasterOverride?.let { name -> all.firstOrNull { it.name == name }?.let { return it } }
        val hour = clock.now(ZoneId.of(settings.timezone)).hour
        return all.firstOrNull { it.isActiveAt(hour) } ?: all.firstOrNull { it.isDefault } ?: all.first()
    }

    private fun fallbackPersona(): DjPersona = DjPersona(name = "Cave FM", subtitle = "Automated")

    companion object {
        const val IDLE_POLL_SEC = 15
        private const val RETENTION_30_DAYS_MS = 30L * 24 * 60 * 60 * 1000L
    }
}
