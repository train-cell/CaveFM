package com.cavefm.radio

import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** An attempt owns exactly one render and at most one play. Its ID fences late results. */
internal class BreakDelivery(
    private val lock: Any,
    private val state: MutableStateFlow<DirectorState>,
    private val scope: CoroutineScope,
    private val context: ContextProvider,
    private val breaks: BreakFactory,
    private val fallbacks: FallbackSource,
    private val shoutouts: ShoutoutSource,
    private val log: BroadcastLogDao,
    private val player: AudioPlayer,
    private val clock: TimeProvider,
    private val telemetry: TelemetrySink?,
    private val transaction: suspend (suspend () -> Unit) -> Unit,
    private val voiceGainFor: () -> Float = { 1f },
    private val sourceTypeProvider: () -> MusicSourceType = { MusicSourceType.SPOTIFY },
    private val onAired: (ArmedBreak, Long) -> Unit,
) {
    private val trace = AttemptTrace(clock, telemetry)
    private var render: Job? = null
    private var playback: Job? = null
    private var activeId: String? = null
    private var activeShoutout: ShoutoutItem? = null
    private var automatic = false
    private var committing = false
    private var fallbackPrepared = false
    private var fallbackAired = false
    private var activeAllowsMetadata = true
    val busy get() = activeId != null || committing

    fun cancel(
        reason: String,
        deadline: Boolean = false,
    ) {
        if (activeId == null || committing) return
        if (automatic && deadline && state.value.phase == DirectorPhase.PRE_GENERATING) telemetry?.recordPregenMissedDeadline()
        render?.cancel()
        playback?.cancel()
        if (state.value.phase == DirectorPhase.ON_AIR) player.stopActive()
        finish(reason)
    }

    private fun emitDecision(
        id: String,
        seg: String?,
        outcome: String,
        reason: String,
        dl: Long? = null,
        rdy: Long? = null,
    ) = BreakCommitter.emitDecision(telemetry, clock.epochMillis(), sourceTypeProvider(), state.value, id, seg, outcome, reason, dl, rdy)

    private fun finish(
        reason: String? = null,
        quote: String? = null,
    ) {
        val bid = activeId
        val wasAuto = automatic
        val seg = state.value.speaking?.segmentType ?: state.value.armed?.segmentType
        trace.finish(reason)
        activeId = null
        activeShoutout = null
        render = null
        playback = null
        if (reason != null) telemetry?.recordFailure(reason)
        if (fallbackPrepared && !fallbackAired && reason != null) telemetry?.recordOfflineFallbackCancelled(reason)
        fallbackPrepared = false
        fallbackAired = false
        if (bid != null) {
            val outcome =
                if (reason == null) {
                    "aired"
                } else if (wasAuto) {
                    "cancelled"
                } else {
                    "failed"
                }
            emitDecision(bid, seg?.name, outcome, reason ?: "aired")
        }
        state.update {
            if (it.phase == DirectorPhase.STOPPED) {
                it
            } else {
                it.copy(
                    phase = DirectorPhase.MONITORING,
                    armed = null,
                    speaking = null,
                    lastQuote = quote ?: it.lastQuote,
                    lastFailure = reason,
                )
            }
        }
    }

    fun prepare(
        decision: FormatClockDecision,
        track: TrackInfo?,
        next: TrackInfo?,
        settings: StationSettings,
        dj: DjPersona,
        message: ShoutoutItem?,
        immediate: Boolean,
        allowsAiMetadata: Boolean = settings.allowSourceMetadataToAi,
        privacyRecheck: () -> Boolean = { allowsAiMetadata },
    ) {
        if (busy || state.value.muted || state.value.outputLost) return
        val id = "brk_" + UUID.randomUUID().toString().take(12)
        automatic = !immediate
        activeId = id
        activeShoutout = message
        activeAllowsMetadata = allowsAiMetadata
        fallbackPrepared = false
        fallbackAired = false
        trace.begin(id, automatic, decision.segment, track)
        emitDecision(id, decision.segment.name, "planned", "started", trace.currentDeadlineMs())
        state.update { it.copy(phase = DirectorPhase.PRE_GENERATING, lastFailure = null) }
        render =
            scope.launch {
                val started = clock.monotonicMillis()
                val (result, cause) =
                    BreakCommitter.produceOrFallback(
                        decision,
                        dj,
                        track,
                        next,
                        message,
                        settings,
                        allowsAiMetadata,
                        log,
                        context,
                        breaks,
                        fallbacks,
                        shoutouts,
                        id,
                        privacyRecheck,
                    )
                currentCoroutineContext().ensureActive()
                synchronized(lock) {
                    if (activeId != id) return@launch
                    if (allowsAiMetadata && !privacyRecheck()) {
                        finish("privacy_revoked")
                        return@launch
                    }
                    if (result == null) {
                        if (automatic && trace.currentDeadlineMs() != null) telemetry?.recordPregenMissedDeadline()
                        cause?.let { telemetry?.recordFailure(it) }
                        finish("no_asset")
                        return@launch
                    }
                    val (artifact, headline) = result
                    val isFallback = artifact.segmentType == SegmentType.OFFLINE_FALLBACK
                    val delivered = message?.takeIf { artifact.segmentType == SegmentType.LISTENER_SHOUTOUT }
                    val armed =
                        BroadcastHistoryHelper
                            .toArmedBreak(artifact, track, delivered?.id, headline)
                            .copy(breakId = id, targetUri = delivered?.requestedTrackUri)
                    trace.armed(armed, cause)
                    fallbackPrepared = isFallback
                    if (isFallback) {
                        telemetry?.recordOfflineFallback()
                        state.update { it.copy(offlineFallbacks = it.offlineFallbacks + 1) }
                    } else if (artifact.llmModel != "prebuilt") {
                        telemetry?.recordTotalPregen((clock.monotonicMillis() - started).coerceAtLeast(0L), automatic)
                    }
                    if (immediate) {
                        play(armed, track)
                    } else {
                        state.update { it.copy(phase = DirectorPhase.ARMED, armed = armed) }
                        when (trace.armedOnTime()) {
                            true -> telemetry?.recordPregenHit()
                            false -> telemetry?.recordPregenMissedDeadline()
                            null -> Unit
                        }
                        emitDecision(id, armed.segmentType.name, "armed", cause ?: "ready", trace.currentDeadlineMs(), clock.epochMillis())
                    }
                }
            }
        render?.invokeOnCompletion { error ->
            if (error != null) {
                synchronized(lock) {
                    if (activeId == id && playback == null) {
                        finish(if (error.message == "privacy_revoked") "privacy_revoked" else "cancelled")
                    }
                }
            }
        }
    }

    fun play(
        cue: ArmedBreak,
        track: TrackInfo?,
    ) {
        if (activeId != cue.breakId || playback != null) return
        val shoutoutSnapshot = activeShoutout
        if (shoutoutSnapshot != null && !DirectorReducer.inWindow(shoutoutSnapshot, clock.epochMillis())) {
            fail(cue, "window_expired")
            return
        }
        trace.playing()
        state.update { it.copy(phase = DirectorPhase.ON_AIR, armed = null, speaking = cue) }
        playback =
            scope.launch {
                try {
                    if (cue.shoutoutId != null) {
                        val liveItem = shoutouts.pending().firstOrNull { it.id == cue.shoutoutId }
                        if (liveItem == null) {
                            fail(cue, "message_cancelled")
                            return@launch
                        }
                        if (!DirectorReducer.inWindow(liveItem, clock.epochMillis())) {
                            fail(cue, "window_expired")
                            return@launch
                        }
                    }
                    val (pcm, sampleRate) = BreakCommitter.decodeAndGainPcm(cue.filePath, voiceGainFor())
                    currentCoroutineContext().ensureActive()
                    val result = player.play(pcm, sampleRate, requiresPause = cue.segmentType == SegmentType.PARODY_SKIT)
                    if (!result.success || result.durationSec <= 0f) {
                        cue.shoutoutId?.let { runCatching { shoutouts.recordFailure(it, "output_error") } }
                        fail(cue, "output_error")
                        return@launch
                    }
                    val now = clock.epochMillis()
                    synchronized(lock) {
                        if (activeId != cue.breakId) return@launch
                        committing = true
                    }
                    withContext(NonCancellable) {
                        BreakCommitter.commitAired(
                            cue,
                            now,
                            track?.takeIf { activeAllowsMetadata },
                            pcm,
                            sampleRate,
                            result.underruns,
                            telemetry,
                            log,
                            shoutouts,
                            context,
                            transaction,
                        )
                        synchronized(lock) {
                            committing = false
                            onAired(cue, now)
                            telemetry?.recordBreakAired(cue.segmentType.name)
                            if (cue.segmentType == SegmentType.OFFLINE_FALLBACK) {
                                fallbackAired = true
                                telemetry?.recordOfflineFallbackAired()
                            }
                            finish(quote = cue.transcript)
                        }
                    }
                } catch (e: CancellationException) {
                    fail(cue, "cancelled")
                    throw e
                } catch (_: Exception) {
                    fail(cue, if (committing) "history_error" else "invalid_audio")
                }
            }
    }

    private fun fail(
        cue: ArmedBreak,
        reason: String,
    ) = synchronized(lock) {
        if (activeId == cue.breakId) {
            committing = false
            finish(reason)
        }
    }
}
