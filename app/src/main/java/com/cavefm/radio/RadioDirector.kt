package com.cavefm.radio

import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import kotlin.random.Random

class RadioDirector(
    internal val music: MusicSource,
    internal val personas: PersonaSource,
    internal val context: ContextProvider,
    internal val breaks: BreakFactory,
    internal val fallbacks: FallbackSource,
    internal val shoutouts: ShoutoutSource,
    internal val logDao: BroadcastLogDao,
    internal val player: AudioPlayer,
    internal val settingsRepo: SettingsRepository,
    internal val clock: TimeProvider,
    internal val scope: CoroutineScope,
    internal val newBreakTarget: (() -> Int)? = null,
    internal val telemetry: TelemetrySink? = null,
    private val breaksCacheDir: File? = null,
    internal val schedule: BroadcastScheduleController? = null,
    internal val continuity: StationContinuity? = null,
    internal val history: com.cavefm.data.db.ListeningHistoryDao? = null,
    internal val voiceGainFor: () -> Float = { 1f },
    internal val columnSeed: Long = 1088L,
    transaction: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    internal val stateFlow = MutableStateFlow(DirectorState())
    val state: StateFlow<DirectorState> = stateFlow.asStateFlow()

    internal var clockState = settingsRepo.loadClock()
    internal var columnState = ColumnState()
    internal var pendingColumnTopic: String? = null
    internal var pendingColumnActive: Boolean = false
    internal var lastHistoryPlayKey: String? = null
    internal val transition = PendingTransitionTracker(PENDING_CHANGE_WINDOW_MS)
    internal var attempted = false
    internal var scheduled: String? = null
    internal var manual: SegmentType? = null
    internal var broadcasterOverride: String? = null
    internal val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    internal var loopJob: Job? = null
    internal val pollMutex = Mutex()
    internal var session = 0L
    internal var stopped = false
    internal var plan: EditorialPlan? = null
    internal var historyWrite: Pair<TrackInfo, MusicSourceType>? = null
    internal var unknownDurationActiveMs = 0L
    internal var lastPollMonoMs = 0L
    internal var lastDecisionReason: String? = null

    internal val delivery =
        BreakDelivery(
            this,
            stateFlow,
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
            voiceGainFor = voiceGainFor,
            sourceTypeProvider = { music.type },
        ) { cue, now ->
            continuity?.aired(cue, plan)
            if (pendingColumnActive) {
                columnState = ColumnScheduler.onAired(columnState, pendingColumnTopic)
                pendingColumnActive = false
                pendingColumnTopic = null
            }
            val cfg = settingsRepo.settings.value.formatClock
            clockState =
                FormatClock.onSegmentAired(clockState, cue.segmentType, now) {
                    newBreakTarget?.invoke() ?: Random.nextInt(cfg.djBreakMinTracks, cfg.djBreakMaxTracks + 1)
                }
            settingsRepo.saveClock(clockState)
            unknownDurationActiveMs = 0L
        }

    @Synchronized
    fun setMuted(muted: Boolean) {
        if (muted) {
            manual = null
            delivery.cancel("muted")
        }
        stateFlow.update { it.copy(muted = muted) }
        wake()
    }

    @Synchronized
    fun setOutputLost(lost: Boolean) {
        if (lost) {
            manual = null
            delivery.cancel("route_lost")
            player.stopActive()
        }
        stateFlow.update { it.copy(outputLost = lost) }
        wake()
    }

    /** FIX-02: revoking metadata sharing immediately cancels in-flight/armed breaks. */
    @Synchronized
    fun onPrivacyRevoked() {
        if (state.value.phase == DirectorPhase.PRE_GENERATING || state.value.phase == DirectorPhase.ARMED) {
            delivery.cancel("privacy_revoked")
            attempted = false
            wake()
        }
    }

    /** NEW-16: enabling strict offline immediately cancels in-flight cloud pre-generation. */
    @Synchronized
    fun cancelForOffline() {
        if (state.value.phase == DirectorPhase.PRE_GENERATING) {
            delivery.cancel("offline_strict")
            attempted = false
            wake()
        }
    }

    /** FIX-07: report demo clip speaking state so UI stays synced with real player callbacks. */
    @Synchronized
    fun setDemoSpeaking(cue: ArmedBreak?) {
        if (music.type != MusicSourceType.DEMO || stopped) return
        stateFlow.update {
            if (it.phase == DirectorPhase.STOPPED) {
                it
            } else {
                it.copy(
                    phase = if (cue != null) DirectorPhase.ON_AIR else DirectorPhase.MONITORING,
                    speaking = cue,
                    lastQuote = cue?.transcript ?: it.lastQuote,
                )
            }
        }
    }

    @Synchronized fun sourceChanged() {
        session++
        delivery.cancel("source_changed")
        continuity?.behavior?.reset()
        schedule?.cancelMusicOnlyTracks()
        manual = null
        transition.reset()
        unknownDurationActiveMs = 0L
        pendingColumnActive = false
        pendingColumnTopic = null
        lastHistoryPlayKey = null
        attempted = false
        scheduled = null
        stateFlow.update { it.copy(currentTrack = null, nextTrack = null) }
        wake()
    }

    @Synchronized
    fun skipCurrentBreak() {
        manual = null
        transition.clearPending()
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
        if (stopped ||
            state.value.muted ||
            state.value.outputLost ||
            state.value.phase == DirectorPhase.ON_AIR ||
            music.type == MusicSourceType.DEMO
        ) {
            return
        }
        delivery.cancel("replaced")
        manual = segment
        wake()
    }

    @Synchronized
    fun start() {
        if (loopJob?.isActive == true) return
        stopped = false
        session++
        lastPollMonoMs = clock.monotonicMillis()
        unknownDurationActiveMs = 0L
        stateFlow.update { it.copy(phase = DirectorPhase.MONITORING) }
        loopJob = scope.launch { runPolling(settingsRepo, telemetry, wakeSignal) }
    }

    @Synchronized
    fun stop() {
        session++
        stopped = true
        loopJob?.cancel()
        loopJob = null
        delivery.cancel("stopped")
        schedule?.cancelMusicOnlyTracks()
        manual = null
        transition.reset()
        unknownDurationActiveMs = 0L
        pendingColumnActive = false
        pendingColumnTopic = null
        lastHistoryPlayKey = null
        attempted = false
        scheduled = null
        player.stopActive()
        stateFlow.update { DirectorState(muted = it.muted, outputLost = it.outputLost) }
    }

    @Synchronized fun queueChanged() {
        session++
        transition.clearPending()
        if (state.value.phase != DirectorPhase.ON_AIR) {
            delivery.cancel("queue_changed")
            attempted = false
        }
        stateFlow.update { it.copy(nextTrack = null) }
        wake()
    }

    fun maintain(clear: Boolean = false) =
        maintainCache(state.value, settingsRepo.settings.value.audio, breaksCacheDir, clock.epochMillis(), clear)

    companion object {
        /** FIX-08: how long an unconfirmed track change may stay pending. */
        const val PENDING_CHANGE_WINDOW_MS = 20_000L
    }
}
