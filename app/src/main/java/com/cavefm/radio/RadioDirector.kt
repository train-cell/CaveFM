package com.cavefm.radio

import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.ZoneId
import kotlin.random.Random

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
    private val newBreakTarget: (() -> Int)? = null,
    private val telemetry: TelemetrySink? = null,
    private val breaksCacheDir: File? = null,
    private val schedule: BroadcastScheduleController? = null,
    private val continuity: StationContinuity? = null,
    transaction: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    private val _state = MutableStateFlow(DirectorState())
    val state: StateFlow<DirectorState> = _state.asStateFlow()

    private var clockState = settingsRepo.loadClock()
    private var previous: TrackInfo? = null
    private var attempted = false
    private var scheduled: String? = null
    private var manual: SegmentType? = null
    private var broadcasterOverride: String? = null
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    private var loopJob: Job? = null
    private val pollMutex = Mutex()
    private var session = 0L
    private var stopped = false
    private var plan: EditorialPlan? = null
    private val delivery =
        BreakDelivery(
            this,
            _state,
            scope,
            context,
            breaks,
            fallbacks,
            shoutouts,
            logDao,
            player,
            clock,
            telemetry,
            transaction,
        ) { cue, now ->
            continuity?.aired(cue, plan)
            val cfg = settingsRepo.settings.value.formatClock
            clockState =
                FormatClock.onSegmentAired(clockState, cue.segmentType, now) {
                    newBreakTarget?.invoke() ?: Random.nextInt(cfg.djBreakMinTracks, cfg.djBreakMaxTracks + 1)
                }
            settingsRepo.saveClock(clockState)
        }

    @Synchronized
    fun setMuted(muted: Boolean) {
        if (muted) {
            manual = null
            delivery.cancel("muted")
        }
        _state.update { it.copy(muted = muted) }
        wake()
    }

    @Synchronized
    fun setOutputLost(lost: Boolean) {
        if (lost) {
            manual = null
            delivery.cancel("route_lost")
            player.stopActive()
        }
        _state.update { it.copy(outputLost = lost) }
        wake()
    }

    @Synchronized fun sourceChanged() {
        session++
        delivery.cancel("source_changed")
        continuity?.behavior?.reset()
        manual = null
        previous = null
        attempted = false
        scheduled = null
        _state.update { it.copy(currentTrack = null, nextTrack = null) }
        wake()
    }

    @Synchronized
    fun skipCurrentBreak() {
        manual = null
        delivery.cancel("skipped")
    }

    @Synchronized
    fun seedFormatClock(state: FormatClockState) {
        clockState = state
    }

    @Synchronized
    fun setBroadcasterOverride(name: String?) {
        broadcasterOverride = name
        wake()
    }

    fun wake() {
        wakeSignal.trySend(Unit)
    }

    fun forceBreak() = triggerImmediate(SegmentType.TRACK_BRIDGE)

    fun dropStinger() = triggerImmediate(SegmentType.STINGER)

    fun playSkit() = triggerImmediate(SegmentType.PARODY_SKIT)

    @Synchronized
    private fun triggerImmediate(segment: SegmentType) {
        if (stopped || state.value.muted || state.value.outputLost || state.value.phase == DirectorPhase.ON_AIR) return
        delivery.cancel("replaced")
        manual = segment
        wake()
    }

    @Synchronized
    fun start() {
        if (loopJob?.isActive == true) return
        stopped = false
        session++
        _state.update { it.copy(phase = DirectorPhase.MONITORING) }
        loopJob =
            scope.launch {
                runPolling(settingsRepo, telemetry, wakeSignal)
            }
    }

    @Synchronized
    fun stop() {
        session++
        stopped = true
        loopJob?.cancel()
        loopJob = null
        delivery.cancel("stopped")
        manual = null
        previous = null
        attempted = false
        scheduled = null
        player.stopActive()
        _state.update { DirectorState(muted = it.muted, outputLost = it.outputLost) }
    }

    /** Serialize input snapshots. No network request or playback holds the command lock. */
    suspend fun pollOnce() =
        pollMutex.withLock {
            val token = synchronized(this) { if (stopped) return@withLock else session }
            val settings = settingsRepo.settings.value
            val cfg = settings.formatClock
            val start = clock.epochMillis()
            val track = optional { music.state() }
            telemetry?.recordSpotifyPoll(clock.epochMillis() - start)
            val all = personas.all().filter { it.enabled }
            val hour = clock.now(ZoneId.of(settings.timezone)).hour
            val shift = all.firstOrNull { it.isActiveAt(hour) } ?: all.firstOrNull { it.isDefault } ?: all.firstOrNull()
            currentCoroutineContext().ensureActive()
            val suppressed = schedule?.isVoiceSuppressed(settings) == true
            val privacy = music.capabilities.let { it.copy(allowsAiMetadata = it.allowsAiMetadata && settings.allowSourceMetadataToAi) }
            val due = DirectorReducer.due(track, cfg, telemetry?.pregenBudgetMs())
            val needsNext =
                synchronized(this) {
                    if (session != token) return@withLock
                    if (privacy.allowsAiMetadata)continuity?.behavior?.onPoll(track, true) else continuity?.behavior?.reset()
                    val dj = all.firstOrNull { it.name == broadcasterOverride } ?: shift
                    val changed = DirectorReducer.changed(previous, track)
                    val last = previous
                    if (track != null) previous = track
                    _state.update { it.copy(currentTrack = track, activePersona = dj, nextTrack = if (changed) null else it.nextTrack) }
                    if (suppressed || music.type == MusicSourceType.DEMO) {
                        delivery.cancel("quiet")
                        manual = null
                        attempted = false
                        return@withLock
                    }
                    if (changed) {
                        attempted = false
                        if (last != null) {
                            clockState = FormatClock.onTrackPlayed(clockState)
                            settingsRepo.saveClock(clockState)
                            val cue = state.value.armed
                            if (cue != null && DirectorReducer.canFire(cue, last, track)) {
                                delivery.play(cue, track)
                            } else if (state.value.phase != DirectorPhase.ON_AIR) {
                                delivery.cancel(if (cue != null) "queue_changed" else "deadline", deadline = true)
                            }
                        }
                    } else if (settings.outroTalkoverEnabled) {
                        val cue = state.value.armed
                        if (cue != null && DirectorReducer.shouldFireOutro(cue, track, state.value.nextTrack, true)) {
                            delivery.play(cue, track)
                        }
                    }
                    if (delivery.busy || state.value.muted || state.value.outputLost) return@withLock
                    changed || (due && !attempted) || state.value.nextTrack == null
                }
            val next = if (needsNext) optional { music.nextInQueue() } else state.value.nextTrack
            val handover =
                synchronized(this) { broadcasterOverride == null && scheduled != null && shift != null && scheduled != shift.name }
            val pending = if (due && !attempted) DirectorReducer.eligibleMessage(shoutouts.pending(), next) else null
            val newsDue = due && !attempted && pending == null && FormatClock.newsDue(clockState, cfg, clock.epochMillis())
            val news = newsDue && optional { context.freshHeadline() } != null
            currentCoroutineContext().ensureActive()
            val playlist =
                synchronized(this) {
                    if (session != token || delivery.busy || state.value.muted || state.value.outputLost) return@withLock
                    _state.update { it.copy(nextTrack = next) }
                    val outgoing = scheduled
                    scheduled = shift?.name
                    if (manual == null && !handover && schedule?.shouldTriggerMorningWakeup(settings) == true && track?.isPlaying == true) {
                        // Reserve this morning's slot even if synthesis fails or a stored clip plays.
                        schedule.markMorningWakeupFired(settings)
                        manual = SegmentType.TIME_WEATHER
                    }
                    val immediate = manual != null
                    val decision =
                        when {
                            immediate -> FormatClockDecision(requireNotNull(manual), false)
                            handover -> FormatClockDecision(SegmentType.SHIFT_HANDOVER, false)
                            !due || attempted -> null
                            else -> FormatClock.decide(clockState, cfg, pending != null, false, newsDue, news)
                        } ?: return@withLock
                    manual = null
                    attempted = true
                    val persona =
                        state.value.activePersona ?: DjPersona(name = settings.stationName, fxPreset = settings.audio.defaultFxPreset)
                    if (!immediate && (continuity?.budget?.usedSeconds() ?: 0f) >= settings.voiceBudgetSecPer30Min)return@withLock
                    plan = continuity?.plan(decision.segment, persona, outgoing, all, settings)
                    delivery.prepare(
                        decision.copy(plan = plan),
                        com.cavefm.music.MetadataPrivacyGate
                            .forDirector(track, privacy),
                        com.cavefm.music.MetadataPrivacyGate
                            .forDirector(next, privacy),
                        settings,
                        persona,
                        pending?.takeIf { decision.segment == SegmentType.LISTENER_SHOUTOUT },
                        immediate,
                    )
                    shift?.assignedPlaylistUri?.takeIf { handover && !immediate && music.type == MusicSourceType.SPOTIFY }
                }
            playlist?.let { optional { music.playContext(it) } }
            Unit
        }

    @Synchronized fun queueChanged() {
        session++
        if (state.value.phase != DirectorPhase.ON_AIR) {
            delivery.cancel("queue_changed")
            attempted = false
        }
        _state.update { it.copy(nextTrack = null) }
        wake()
    }

    fun maintain(clear: Boolean = false) =
        maintainCache(state.value, settingsRepo.settings.value.audio, breaksCacheDir, clock.epochMillis(), clear)
}
