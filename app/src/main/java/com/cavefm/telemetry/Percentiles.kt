package com.cavefm.telemetry

/**
 * FIX-10: one percentile rule for every consumer (Health, adaptive pre-gen,
 * history, Prometheus). Nearest rank on sorted values: position ceil(p/100 * n)
 * from 1. Empty sample sets are unknown (null), never zero.
 */
object Percentiles {
    fun of(
        values: List<Long>,
        percent: Int,
    ): Long? {
        if (values.isEmpty() || percent !in 1..100) return null
        val sorted = values.sorted()
        val rank = ((percent.toLong() * sorted.size + 99) / 100).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    fun p95(values: List<Long>): Long? = of(values, 95)

    fun p50(values: List<Long>): Long? = of(values, 50)

    fun p10(values: List<Long>): Long? = of(values, 10)
}

/** Thread-safe bounded rolling latency window using nearest-rank [Percentiles]. */
internal class RollingWindow(
    private val capacity: Int,
) {
    private val samples = ArrayDeque<Long>(capacity)
    private var sum = 0L

    @Synchronized
    fun add(value: Long) {
        if (samples.size == capacity) sum -= samples.removeFirst()
        samples.addLast(value)
        sum += value
    }

    @Synchronized
    fun stats(): com.cavefm.domain.model.LatencyStats {
        if (samples.isEmpty()) {
            return com.cavefm.domain.model
                .LatencyStats()
        }
        val sorted = samples.sorted()
        val n = sorted.size
        return com.cavefm.domain.model.LatencyStats(
            last = samples.last(),
            avg = sum / n,
            p50 = Percentiles.p50(sorted) ?: sorted[0],
            p95 = Percentiles.p95(sorted) ?: sorted[n - 1],
            count = n,
        )
    }
}
