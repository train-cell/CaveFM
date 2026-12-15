package com.cavefm.telemetry

import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.radio.PipelineStage
import com.cavefm.radio.PipelineStepperState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Thread-safe rolling-window latency statistics (N=100) plus station
 * counters, published as an immutable [TelemetrySnapshot] StateFlow.
 */
class TelemetryCollector(
    private val capacity: Int = WINDOW,
    private val onEvent: (com.cavefm.data.db.BreakEvent) -> Unit = {},
) : com.cavefm.radio.TelemetrySink {
    private class RollingWindow(
        private val capacity: Int,
    ) {
        private val samples = ArrayDeque<Long>(capacity)
        private var sum = 0L

        @Synchronized
        fun add(value: Long) {
            if (samples.size == capacity) {
                sum -= samples.removeFirst()
            }
            samples.addLast(value)
            sum += value
        }

        @Synchronized
        fun stats(): LatencyStats {
            if (samples.isEmpty()) return LatencyStats()
            val sorted = samples.sorted()
            val n = sorted.size
            return LatencyStats(
                last = samples.last(),
                avg = sum / n,
                p50 = sorted[percentileIndex(50, n)],
                p95 = sorted[percentileIndex(95, n)],
                count = n,
            )
        }

        private fun percentileIndex(
            percent: Int,
            n: Int,
        ): Int = ((percent.toDouble() / 100.0) * (n - 1)).toInt().coerceIn(0, n - 1)
    }

    private val llm = RollingWindow(capacity)
    private val tts = RollingWindow(capacity)
    private val dsp = RollingWindow(capacity)
    private val totalPregen = RollingWindow(capacity)
    private val spotifyPoll = RollingWindow(capacity)

    private val breaksAired = mutableMapOf<String, Int>()
    private var pregenHits = 0
    private var pregenMissed = 0
    private var offlineFallbacks = 0
    private var scriptRepairs = 0
    private var keyMetrics: List<KeyModelMetrics> = emptyList()
    private var device: DeviceHealth = DeviceHealth()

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
        current.update { old ->
            when {
                event.status == "planned" -> PipelineStepperState(event.breakId, PipelineStage.SCRIPT)
                event.breakId != old.breakId -> old
                event.status == "armed" || event.status == "playing" -> {
                    val cache = event.source == "cache" || event.source == "fallback"
                    val src = if (cache)PipelineStepperState(event.breakId, isPrebuilt = true) else old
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

    override fun recordAudio(
        quality: com.cavefm.audio.dsp.ProgramQuality,
        underruns: Int?,
    ) {
        _snapshot.update { it.copy(peakDb = quality.peakDb, lufs = quality.lufs, underruns = underruns) }
    }

    override fun recordFailure(reason: String) {
        _snapshot.update { s -> s.copy(failures = s.failures + (reason to (s.failures.getOrDefault(reason, 0) + 1))) }
    }

    override fun pregenBudgetMs() =
        snapshot.value.totalPregen
            .takeIf { it.count >= 5 }
            ?.p95

    override fun recordLlm(ms: Long) = record(llm, ms)

    override fun recordTts(ms: Long) = record(tts, ms)

    override fun recordDsp(ms: Long) = record(dsp, ms)

    override fun recordTotalPregen(ms: Long) = record(totalPregen, ms)

    override fun recordSpotifyPoll(ms: Long) = record(spotifyPoll, ms)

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

    override fun recordScriptRepair() =
        synchronized(this) {
            scriptRepairs++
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
        _snapshot.update {
            it.copy(
                llm = llm.stats(),
                tts = tts.stats(),
                dsp = dsp.stats(),
                totalPregen = totalPregen.stats(),
                spotifyPoll = spotifyPoll.stats(),
                breaksAiredByType = breaksAired.toMap(),
                pregenHits = pregenHits,
                pregenMissedDeadlines = pregenMissed,
                offlineFallbacks = offlineFallbacks,
                scriptRepairs = scriptRepairs,
                keyMetrics = keyMetrics,
                device = device,
            )
        }
    }

    companion object {
        const val WINDOW = 100
    }
}
