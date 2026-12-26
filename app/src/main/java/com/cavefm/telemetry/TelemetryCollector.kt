package com.cavefm.telemetry

import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.PipelineStage
import com.cavefm.radio.PipelineStepperState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Thread-safe rolling-window latency statistics (N=100) using nearest-rank
 * [Percentiles], per-source polls, separated auto/manual pregen, fallback
 * prepared/aired/cancelled counters, queue-drop visibility, and broadcast durations.
 */
class TelemetryCollector(
    private val capacity: Int = WINDOW,
    private val onEvent: (com.cavefm.data.db.BreakEvent) -> Unit = {},
    private val onDecision: (com.cavefm.data.db.BreakDecisionEntity) -> Unit = {},
) : com.cavefm.radio.TelemetrySink {
    private val llm = RollingWindow(capacity)
    private val tts = RollingWindow(capacity)
    private val dsp = RollingWindow(capacity)
    private val totalPregen = RollingWindow(capacity)
    private val autoPregen = RollingWindow(capacity)
    private val spotifyPoll = RollingWindow(capacity)
    private val pollBySource = mutableMapOf<String, RollingWindow>()

    private val breaksAired = mutableMapOf<String, Int>()
    private val sessionAttempts = LinkedHashMap<String, com.cavefm.data.db.BreakEvent>()
    private var pregenHits = 0
    private var pregenMissed = 0
    private var offlineFallbacks = 0
    private var offlineFallbacksAired = 0
    private var offlineFallbacksCancelled = 0
    private val offlineFallbacksCancelledByCause = mutableMapOf<String, Int>()
    private var scriptRepairs = 0
    private var keyMetrics: List<KeyModelMetrics> = emptyList()
    private var device: DeviceHealth = DeviceHealth()
    private val queueDrops = mutableMapOf<String, Int>()
    private var lastGoodWriteEpochMs = 0L
    private var broadcastUptimeMs = 0L
    private var confirmedPlaybackMs = 0L

    private val _snapshot = MutableStateFlow(TelemetrySnapshot())
    val snapshot: StateFlow<TelemetrySnapshot> = _snapshot.asStateFlow()

    private val current = MutableStateFlow(PipelineStepperState())
    val pipeline = current.asStateFlow()

    override fun recordStage(
        id: String,
        stage: PipelineStage,
        model: String?,
        ms: Long,
    ) {
        current.update { previous ->
            if (previous.breakId != id || previous.stage.ordinal >= stage.ordinal) {
                previous
            } else {
                when (stage) {
                    PipelineStage.VOICE -> previous.copy(stage = stage, scriptModel = model, scriptMs = ms)
                    PipelineStage.DSP -> previous.copy(stage = stage, voiceModel = model, voiceMs = ms)
                    else -> previous
                }
            }
        }
    }

    override fun recordAttempt(event: com.cavefm.data.db.BreakEvent) {
        synchronized(this) {
            sessionAttempts[event.breakId] = event
            if (sessionAttempts.size > 500) sessionAttempts.remove(sessionAttempts.keys.first())
            publish()
        }
        current.update { old ->
            when {
                event.status == "planned" -> PipelineStepperState(event.breakId, PipelineStage.SCRIPT)
                event.breakId != old.breakId -> old
                event.status == "armed" || event.status == "playing" -> {
                    val cache = event.source == "cache" || event.source == "fallback"
                    val src = if (cache) PipelineStepperState(event.breakId, isPrebuilt = true) else old
                    src.copy(
                        stage = PipelineStage.PLAY,
                        ready = event.status == "armed",
                        dspMs = event.dspMs?.takeUnless { cache },
                        errorReason = event.reason,
                    )
                }
                event.status == "aired" -> old.copy(stage = PipelineStage.DONE, ready = false)
                else -> old.copy(stage = PipelineStage.FAILED, errorReason = event.reason ?: event.status, ready = false)
            }
        }
        onEvent(event)
    }

    override fun recordDecision(decision: com.cavefm.data.db.BreakDecisionEntity) {
        onDecision(decision)
    }

    override fun recordAudio(
        quality: com.cavefm.audio.dsp.ProgramQuality,
        underruns: Int?,
    ) {
        _snapshot.update { it.copy(peakDb = quality.peakDb, lufs = quality.lufs, underruns = underruns) }
    }

    override fun recordFailure(reason: String) {
        _snapshot.update { s -> s.copy(failures = s.failures + (reason to (s.failures.getOrDefault(reason, 0) + 1))) }
    }

    /** FIX-10: Adaptive pregen budget reads ONLY automatic live samples with conservative floor n >= 5. */
    override fun pregenBudgetMs(): Long? =
        synchronized(this) {
            autoPregen.stats().takeIf { it.count >= MIN_ADAPTIVE_SAMPLES }?.p95
        }

    override fun recordLlm(ms: Long) = record(llm, ms)

    override fun recordTts(ms: Long) = record(tts, ms)

    override fun recordDsp(ms: Long) = record(dsp, ms)

    override fun recordTotalPregen(ms: Long) = recordTotalPregen(ms, automatic = true)

    override fun recordTotalPregen(
        ms: Long,
        automatic: Boolean,
    ) = synchronized(this) {
        totalPregen.add(ms)
        if (automatic) autoPregen.add(ms)
        publish()
    }

    override fun recordSourcePoll(
        source: MusicSourceType,
        ms: Long,
    ) = synchronized(this) {
        val safeMs = ms.coerceAtLeast(0L)
        pollBySource.getOrPut(source.name) { RollingWindow(capacity) }.add(safeMs)
        if (source == MusicSourceType.SPOTIFY) spotifyPoll.add(safeMs)
        publish()
    }

    override fun recordSpotifyPoll(ms: Long) = recordSourcePoll(MusicSourceType.SPOTIFY, ms)

    private fun record(
        window: RollingWindow,
        ms: Long,
    ) = synchronized(this) {
        window.add(ms)
        publish()
    }

    override fun recordBreakAired(segmentType: String) =
        synchronized(this) {
            breaksAired[segmentType] = (breaksAired[segmentType] ?: 0) + 1
            publish()
        }

    override fun recordPregenHit() =
        synchronized(this) {
            pregenHits++
            publish()
        }

    override fun recordPregenMissedDeadline() =
        synchronized(this) {
            pregenMissed++
            publish()
        }

    override fun recordOfflineFallback() =
        synchronized(this) {
            offlineFallbacks++
            publish()
        }

    override fun recordOfflineFallbackAired() =
        synchronized(this) {
            offlineFallbacksAired++
            publish()
        }

    override fun recordOfflineFallbackCancelled(reason: String) =
        synchronized(this) {
            offlineFallbacksCancelled++
            val safe = reason.ifBlank { "cancelled" }.take(32)
            offlineFallbacksCancelledByCause[safe] = (offlineFallbacksCancelledByCause[safe] ?: 0) + 1
            publish()
        }

    override fun recordScriptRepair() =
        synchronized(this) {
            scriptRepairs++
            publish()
        }

    fun recordQueueDrop(
        queue: String,
        count: Int = 1,
    ) = synchronized(this) {
        queueDrops[queue] = (queueDrops[queue] ?: 0) + count
        publish()
    }

    fun queueDropCount(queue: String): Int = synchronized(this) { queueDrops[queue] ?: 0 }

    fun recordGoodWrite(epochMs: Long) =
        synchronized(this) {
            lastGoodWriteEpochMs = epochMs
            publish()
        }

    /** FIX-20: accumulate monotonic broadcast & confirmed playback durations cleanly. */
    fun addDurations(
        broadcastDeltaMs: Long,
        playbackDeltaMs: Long,
    ) = synchronized(this) {
        if (broadcastDeltaMs > 0L) broadcastUptimeMs += broadcastDeltaMs
        if (playbackDeltaMs > 0L) confirmedPlaybackMs += playbackDeltaMs
        publish()
    }

    fun updateKeyMetrics(metrics: List<KeyModelMetrics>) =
        synchronized(this) {
            keyMetrics = metrics
            publish()
        }

    fun updateDevice(health: DeviceHealth) =
        synchronized(this) {
            device = health
            publish()
        }

    private fun publish() {
        // FIX-09: Derive session SLA from the exact same DeliveryMetrics rules as Health when attempts exist.
        val (hits, missed) =
            if (sessionAttempts.isNotEmpty()) {
                val m = DeliveryMetrics.from(sessionAttempts.values.toList())
                m.ready to (m.eligible - m.ready).coerceAtLeast(0)
            } else {
                pregenHits to pregenMissed
            }
        _snapshot.update {
            it.copy(
                llm = llm.stats(),
                tts = tts.stats(),
                dsp = dsp.stats(),
                totalPregen = totalPregen.stats(),
                autoPregen = autoPregen.stats(),
                spotifyPoll = spotifyPoll.stats(),
                pollBySource = pollBySource.mapValues { (_, w) -> w.stats() },
                breaksAiredByType = breaksAired.toMap(),
                pregenHits = hits,
                pregenMissedDeadlines = missed,
                offlineFallbacks = offlineFallbacks,
                offlineFallbacksAired = offlineFallbacksAired,
                offlineFallbacksCancelled = offlineFallbacksCancelled,
                offlineFallbacksCancelledByCause = offlineFallbacksCancelledByCause.toMap(),
                scriptRepairs = scriptRepairs,
                keyMetrics = keyMetrics,
                device = device,
                queueDrops = queueDrops.toMap(),
                lastGoodWriteEpochMs = lastGoodWriteEpochMs,
                broadcastUptimeSec = broadcastUptimeMs / 1000L,
                confirmedPlaybackSec = confirmedPlaybackMs / 1000L,
            )
        }
    }

    companion object {
        const val WINDOW = 100
        const val MIN_ADAPTIVE_SAMPLES = 5
    }
}
