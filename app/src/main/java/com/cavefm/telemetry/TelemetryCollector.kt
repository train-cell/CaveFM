package com.cavefm.telemetry

import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.KeyModelMetrics
import com.cavefm.domain.model.LatencyStats
import com.cavefm.domain.model.TelemetrySnapshot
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
