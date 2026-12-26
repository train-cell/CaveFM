package com.cavefm.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Injectable clock so every time-dependent module (cooldowns, shift windows,
 * cache expiry, telemetry windows) is deterministic under test.
 */
interface TimeProvider {
    fun epochMillis(): Long

    /** Monotonic elapsed milliseconds for durations (immune to wall-clock adjustments). */
    fun monotonicMillis(): Long = epochMillis()

    fun now(zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime
}

class SystemTimeProvider : TimeProvider {
    override fun epochMillis(): Long = System.currentTimeMillis()

    override fun monotonicMillis(): Long = android.os.SystemClock.elapsedRealtime()

    override fun now(zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(epochMillis()).atZone(zone)
}
