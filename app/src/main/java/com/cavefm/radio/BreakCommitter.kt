package com.cavefm.radio

import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.audio.dsp.ProgramMeter
import com.cavefm.audio.dsp.ProgramQuality
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.TrackInfo
import java.io.File

/** Keeps [BreakDelivery] under 300 LOC by encapsulating audio gain/limit, transactional commit & decisions. */
internal object BreakCommitter {
    fun decodeAndGainPcm(
        filePath: String,
        gainLinear: Float,
    ): Pair<FloatArray, Int> {
        val wav = WavCodec.decode(File(filePath).readBytes())
        val gain = gainLinear.coerceIn(0.1f, 4.0f)
        val scaled = FloatArray(wav.samples.size) { (wav.samples[it] / 32768f) * gain }
        val pcm = DynamicsProcessor.limit(scaled, ceilingDb = -1.5)
        return pcm to wav.sampleRate
    }

    suspend fun produceOrFallback(
        decision: FormatClockDecision,
        dj: com.cavefm.domain.model.DjPersona,
        track: TrackInfo?,
        next: TrackInfo?,
        message: com.cavefm.domain.model.ShoutoutItem?,
        settings: com.cavefm.domain.model.StationSettings,
        allowsAiMetadata: Boolean,
        log: BroadcastLogDao,
        context: ContextProvider,
        breaks: BreakFactory,
        fallbacks: FallbackSource,
        shoutouts: ShoutoutSource,
        id: String,
        privacyRecheck: () -> Boolean,
    ): Pair<Pair<BreakArtifact, String?>?, String?> {
        var cause: String? = null
        val res =
            try {
                if (message != null && !message.allowAiProvider && !settings.localLanAi.localOnly) {
                    error("provider_consent_required")
                }
                BroadcastHistoryHelper.produceLive(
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
                    id,
                    privacyRecheck,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                cause = failureReason(e)
                if (message != null && decision.segment == com.cavefm.domain.model.SegmentType.LISTENER_SHOUTOUT) {
                    runCatching { shoutouts.recordFailure(message.id, cause) }
                }
                try {
                    fallbacks.random()
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }?.let { it to null }
            }
        return res to cause
    }

    suspend fun commitAired(
        cue: ArmedBreak,
        now: Long,
        track: TrackInfo?,
        pcm: FloatArray,
        sampleRate: Int,
        underruns: Int?,
        telemetry: TelemetrySink?,
        log: BroadcastLogDao,
        shoutouts: ShoutoutSource,
        context: ContextProvider,
        transaction: suspend (suspend () -> Unit) -> Unit,
    ) {
        val quality = if (sampleRate >= 8000) ProgramMeter.read(pcm, sampleRate) else ProgramQuality(null, null)
        telemetry?.recordAudio(quality, underruns)
        transaction {
            log.insert(
                BroadcastHistoryHelper
                    .toLogEntity(cue, now, track?.displayName)
                    .copy(
                        breakId = cue.breakId,
                        peakDb = quality.peakDb,
                        lufs = quality.lufs,
                        underruns = underruns,
                    ),
            )
            cue.shoutoutId?.let { shoutouts.consume(it) }
            cue.newsTitle?.let { context.markHeadlineUsed(it) }
        }
    }

    fun emitDecision(
        telemetry: TelemetrySink?,
        nowEpochMs: Long,
        source: MusicSourceType,
        state: DirectorState,
        breakId: String,
        segment: String?,
        outcome: String,
        reason: String,
        deadlineMs: Long? = null,
        readyMs: Long? = null,
    ) {
        telemetry?.recordDecision(
            BreakDecisionEntity(
                decisionId = "dec_$breakId",
                breakId = breakId,
                createdAtEpochMs = nowEpochMs,
                source = source.name,
                outputState = if (state.outputLost) "lost" else "ok",
                phase = state.phase.name,
                segment = segment,
                outcome = outcome,
                reason = reason,
                deadlineMs = deadlineMs,
                readyMs = readyMs,
            ),
        )
    }
}
