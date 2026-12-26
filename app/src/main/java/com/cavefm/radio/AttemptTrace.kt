package com.cavefm.radio

import com.cavefm.brain.AllProvidersExhaustedException
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BreakEvent
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Snapshots are immutable. Publish only under the director's command lock. */
internal class AttemptTrace(
    private val clock: TimeProvider,
    private val sink: TelemetrySink?,
) {
    private var event: BreakEvent? = null
    private var deadline: Long? = null

    fun begin(
        id: String,
        automatic: Boolean,
        segment: SegmentType,
        track: TrackInfo?,
    ) {
        val now = clock.epochMillis()
        deadline = track?.takeIf { automatic && it.durationMs > 0 }?.let { now + it.durationMs - it.progressMs }
        publish(BreakEvent(id, now, "planned", automatic, segment.name))
    }

    fun armed(
        cue: ArmedBreak,
        reason: String?,
    ) {
        val e = event ?: return
        val now = clock.epochMillis()
        val source =
            when {
                cue.segmentType == SegmentType.OFFLINE_FALLBACK -> "fallback"
                cue.llmModel == "prebuilt" -> "cache"
                else -> "live"
            }
        publish(
            e.copy(
                status = "armed",
                readyMs = now,
                marginMs = deadline?.minus(now),
                source = source,
                llmMs = cue.llmMs,
                ttsMs = cue.ttsMs,
                dspMs = cue.dspMs,
                model = cue.llmModel,
                voice = cue.ttsModel,
                reason = reason,
            ),
        )
        reason?.let { sink?.recordFailure(it) }
    }

    /** FIX-09: timeliness of the armed attempt from the same event; null deadline = unknown. */
    fun armedOnTime(): Boolean? = event?.marginMs?.let { it >= 0L }

    fun currentDeadlineMs(): Long? = deadline

    fun playing() {
        event?.let { publish(it.copy(status = "playing", playedMs = clock.epochMillis())) }
    }

    fun finish(
        reason: String?,
        cause: String? = null,
    ) {
        val e = event ?: return
        val now = clock.epochMillis()
        val finalMargin =
            e.marginMs ?: if (reason != null && reason !in com.cavefm.telemetry.DeliveryMetrics.CANCELLED_STATUSES) {
                deadline?.minus(now)
            } else {
                null
            }
        publish(
            e.copy(
                status = reason ?: "aired",
                endedMs = now,
                marginMs = finalMargin,
                reason = cause ?: e.reason ?: reason,
            ),
        )
        event = null
    }

    private fun publish(e: BreakEvent) {
        event = e
        sink?.recordAttempt(e)
    }
}

internal fun failureReason(e: Exception): String =
    when {
        e.message == "provider_consent_required" -> "provider_consent_required"
        e is AllProvidersExhaustedException -> "all_providers_exhausted"
        e is UnknownHostException -> "network_offline"
        e is SocketTimeoutException -> "provider_timeout"
        else -> "render_error"
    }
