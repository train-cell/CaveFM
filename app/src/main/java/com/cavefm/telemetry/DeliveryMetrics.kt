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
    val cancelled: Int = 0,
    val fallbackPrepared: Int = 0,
    val fallbackCancelled: Int = 0,
    val totalCompletedAutomatic: Int = original + fallback + failed,
) {
    val airedTotal: Int get() = original + fallback

    companion object {
        val CANCELLED_STATUSES =
            setOf(
                "stopped",
                "muted",
                "quiet",
                "skipped",
                "replaced",
                "queue_changed",
                "message_cancelled",
                "cancelled",
                "privacy_revoked",
                "window_expired",
                "transition_timeout",
            )

        fun from(events: List<BreakEvent>): DeliveryMetrics {
            val automatic = events.filter { it.automatic }
            val cancelledEvents = automatic.filter { it.status in CANCELLED_STATUSES }
            val nonCancelled = automatic.filter { it.status !in CANCELLED_STATUSES }
            val complete = nonCancelled.filter { it.endedMs != null }
            val aired = complete.filter { it.status == "aired" }
            val live = complete.filter { it.source == "live" }
            val durations = live.mapNotNull { e -> e.readyMs?.minus(e.startedMs)?.coerceAtLeast(0L) }
            // FIX-09: timeliness comes from the same event and window: readyAt <= deadline.
            // Events without a deadline are unknown and excluded from the timeliness ratio.
            val timed = complete.filter { it.marginMs != null }
            val fallbackPrepared = automatic.count { it.source == "fallback" }
            val fallbackAired = aired.count { it.source == "fallback" }
            val fallbackCancelled = cancelledEvents.count { it.source == "fallback" }
            return DeliveryMetrics(
                ready = timed.count { it.readyMs != null && (it.marginMs ?: -1L) >= 0L },
                eligible = timed.size,
                original = aired.count { it.source != "fallback" },
                fallback = fallbackAired,
                failed = complete.size - aired.size,
                unknown = nonCancelled.size - complete.size,
                marginP10 = Percentiles.p10(live.mapNotNull { it.marginMs }),
                totalP95 = Percentiles.p95(durations),
                durations = durations,
                cancelled = cancelledEvents.size,
                fallbackPrepared = fallbackPrepared,
                fallbackCancelled = fallbackCancelled,
                totalCompletedAutomatic = complete.size,
            )
        }
    }
}
