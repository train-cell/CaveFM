package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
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
import java.io.File
import java.util.UUID

/** An attempt owns exactly one render and at most one play. Its ID fences late results.
 * Commands and completion transitions share the director's lock. IO never holds it.
 */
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
    private val onAired: (ArmedBreak, Long) -> Unit,
) {
    private val trace = AttemptTrace(clock, telemetry)
    private var render: Job? = null
    private var playback: Job? = null
    private var activeId: String? = null
    private var automatic = false
    private var committing = false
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

    private fun finish(
        reason: String? = null,
        quote: String? = null,
    ) {
        trace.finish(reason)
        activeId = null
        render = null
        playback = null
        if (reason != null) telemetry?.recordFailure(reason)
        state.update {
            if (it.phase ==
                DirectorPhase.STOPPED
            ) {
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
    ) {
        if (busy || state.value.muted || state.value.outputLost) return
        val id = "brk_" + UUID.randomUUID().toString().take(12)
        automatic = !immediate
        activeId = id
        trace.begin(id, automatic, decision.segment, track)
        state.update { it.copy(phase = DirectorPhase.PRE_GENERATING, lastFailure = null) }
        render =
            scope.launch {
                val started = clock.epochMillis()
                var cause: String? = null
                val result =
                    try {
                        BroadcastHistoryHelper.produceLive(
                            decision,
                            dj,
                            track,
                            next,
                            message?.let { it.sender + ": " + it.message },
                            settings,
                            log,
                            context,
                            breaks,
                            id,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        cause = failureReason(e)
                        val fallback =
                            try {
                                fallbacks.random()
                            } catch (
                                cancel: CancellationException,
                            ) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                        fallback?.let { it to null }
                    }
                currentCoroutineContext().ensureActive()
                synchronized(lock) {
                    if (activeId != id) return@launch
                    if (result == null) {
                        if (automatic) telemetry?.recordPregenMissedDeadline()
                        cause?.let { telemetry?.recordFailure(it) }
                        finish("no_asset")
                        return@launch
                    }
                    val (artifact, headline) = result
                    val fallback = artifact.segmentType == SegmentType.OFFLINE_FALLBACK
                    val delivered = message?.takeIf { artifact.segmentType == SegmentType.LISTENER_SHOUTOUT }
                    val armed =
                        BroadcastHistoryHelper
                            .toArmedBreak(artifact, track, delivered?.id, headline)
                            .copy(breakId = id, targetUri = delivered?.requestedTrackUri)
                    trace.armed(armed, cause)
                    if (fallback) {
                        telemetry?.recordOfflineFallback()
                        state.update { it.copy(offlineFallbacks = it.offlineFallbacks + 1) }
                    } else if (artifact.llmModel != "prebuilt") {
                        telemetry?.recordTotalPregen(clock.epochMillis() - started)
                    }
                    if (immediate) {
                        play(armed, track)
                    } else {
                        state.update { it.copy(phase = DirectorPhase.ARMED, armed = armed) }
                        telemetry?.recordPregenHit()
                    }
                }
            }
        render?.invokeOnCompletion { error ->
            if (error != null)synchronized(lock) { if (activeId == id && playback == null)finish("cancelled") }
        }
    }

    fun play(
        cue: ArmedBreak,
        track: TrackInfo?,
    ) {
        if (activeId != cue.breakId || playback != null) return
        trace.playing()
        state.update { it.copy(phase = DirectorPhase.ON_AIR, armed = null, speaking = cue) }
        playback =
            scope.launch {
                try {
                    if (cue.shoutoutId != null && shoutouts.pending().none { it.id == cue.shoutoutId }) {
                        fail(cue, "message_cancelled")
                        return@launch
                    }
                    val wav = WavCodec.decode(File(cue.filePath).readBytes())
                    val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
                    currentCoroutineContext().ensureActive()
                    val result = player.play(pcm, wav.sampleRate, requiresPause = cue.segmentType == SegmentType.PARODY_SKIT)
                    if (!result.success || result.durationSec <= 0f) {
                        fail(cue, "output_error")
                        return@launch
                    }
                    val now = clock.epochMillis()
                    synchronized(lock) {
                        if (activeId != cue.breakId) return@launch
                        committing = true
                    }
                    withContext(NonCancellable) {
                        val quality =
                            if (wav.sampleRate >=
                                8000
                            ) {
                                com.cavefm.audio.dsp.ProgramMeter
                                    .read(pcm, wav.sampleRate)
                            } else {
                                com.cavefm.audio.dsp
                                    .ProgramQuality(null, null)
                            }
                        telemetry?.recordAudio(quality, result.underruns)
                        transaction {
                            log.insert(
                                BroadcastHistoryHelper
                                    .toLogEntity(
                                        cue,
                                        now,
                                        track?.displayName,
                                    ).copy(
                                        breakId = cue.breakId,
                                        peakDb = quality.peakDb,
                                        lufs = quality.lufs,
                                        underruns = result.underruns,
                                    ),
                            )
                            cue.shoutoutId?.let { shoutouts.consume(it) }
                            cue.newsTitle?.let { context.markHeadlineUsed(it) }
                        }
                        synchronized(lock) {
                            committing = false
                            onAired(cue, now)
                            telemetry?.recordBreakAired(cue.segmentType.name)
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
