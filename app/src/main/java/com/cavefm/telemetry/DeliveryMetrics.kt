package com.cavefm.telemetry

import com.cavefm.data.db.BreakEvent

data class DeliveryMetrics(
    val ready: Int,
    val eligible: Int,
    val original: Int,
    val fallback: Int,
    val failed: Int,
    val unknown: Int,
    val marginP10: Long?,
    val totalP95: Long?,
    val durations: List<Long>,
) {
    companion object {
        private val excluded = setOf("stopped", "muted", "skipped", "replaced", "queue_changed", "message_cancelled", "cancelled")

        fun from(events: List<BreakEvent>): DeliveryMetrics {
            val automatic = events.filter { it.automatic && it.status !in excluded }
            val complete = automatic.filter { it.endedMs != null }
            val aired = complete.filter { it.status == "aired" }
            val live = complete.filter { it.source == "live" }
            val durations = live.mapNotNull { e -> e.readyMs?.minus(e.startedMs)?.coerceAtLeast(0L) }
            return DeliveryMetrics(
                complete.count { it.readyMs != null && (it.marginMs ?: 0) >= 0 },
                complete.size,
                aired.count { it.source != "fallback" },
                aired.count { it.source == "fallback" },
                complete.size - aired.size,
                automatic.size - complete.size,
                percentile(live.mapNotNull { it.marginMs }, 10),
                percentile(durations, 95),
                durations,
            )
        }

        private fun percentile(
            values: List<Long>,
            p: Int,
        ) = values.sorted().getOrNull((values.size * p + 99) / 100 - 1)
    }
}
