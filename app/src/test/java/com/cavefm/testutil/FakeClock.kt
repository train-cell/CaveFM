package com.cavefm.testutil

import com.cavefm.core.TimeProvider
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicLong

/** Deterministic clock for TDD: advance time explicitly, never sleep. */
class FakeClock(startEpochMs: Long = DEFAULT_START_EPOCH_MS) : TimeProvider {

    private val nowEpochMs = AtomicLong(startEpochMs)

    override fun epochMillis(): Long = nowEpochMs.get()

    override fun now(zone: ZoneId): ZonedDateTime =
        Instant.ofEpochMilli(nowEpochMs.get()).atZone(zone)

    fun advanceBy(millis: Long) {
        nowEpochMs.addAndGet(millis)
    }

    fun set(epochMs: Long) {
        nowEpochMs.set(epochMs)
    }

    companion object {
        /** 2025-01-01T00:00:00Z — deterministic, DST-known start. */
        const val DEFAULT_START_EPOCH_MS = 1735689600000L
    }
}