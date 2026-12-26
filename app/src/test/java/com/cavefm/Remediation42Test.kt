package com.cavefm

import com.cavefm.data.db.BreakEvent
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.MetadataPrivacyGate
import com.cavefm.radio.ColumnScheduler
import com.cavefm.radio.ColumnState
import com.cavefm.radio.DirectorReducer
import com.cavefm.radio.WeeklyShow
import com.cavefm.radio.WeeklyShowScheduler
import com.cavefm.telemetry.DeliveryMetrics
import com.cavefm.telemetry.Percentiles
import com.cavefm.telemetry.ProductionPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Regression checks for the 42-ID remediation (26/12/2026). */
class Remediation42Test {
    // FIX-02: neutral automatic dedication when sharing is off.
    @Test
    fun autoDedicationRespectsMetadataChoice() {
        val neutral = MetadataPrivacyGate.shoutoutForAi("Listener Dedication", "Next up by request: MARKER_46 — ARTIST_87", false)
        assertEquals("A listener dedication is queued for the next track.", neutral)
        val open = MetadataPrivacyGate.shoutoutForAi("Nikos", "Καλή μουσική", true)
        assertEquals("Nikos: Καλή μουσική", open)
        assertNull(MetadataPrivacyGate.shoutoutForAi(null, null, false))
    }

    // FIX-09: timeliness from the same event; unknown deadline excluded.
    @Test
    fun slaCountsOnlyTimedEvents() {
        val late = BreakEvent("b1", 0, "aired", true, "TRACK_BRIDGE", readyMs = 3000, endedMs = 9000, marginMs = -2000, source = "live")
        val ok = BreakEvent("b2", 0, "aired", true, "TRACK_BRIDGE", readyMs = 500, endedMs = 9000, marginMs = 500, source = "live")
        val unknown = BreakEvent("b3", 0, "aired", true, "TRACK_BRIDGE", readyMs = 100, endedMs = 9000, source = "live")
        val m = DeliveryMetrics.from(listOf(late, ok, unknown))
        assertEquals(1, m.ready)
        assertEquals(2, m.eligible)
        assertEquals(3, m.original)
    }

    // FIX-10: one nearest-rank p95 everywhere.
    @Test
    fun p95IsNearestRank() {
        val sample = listOf(1L, 1L, 1L, 1L, 20L)
        assertEquals(20L, Percentiles.p95(sample))
        assertNull(Percentiles.p95(emptyList()))
        assertEquals(1L, Percentiles.p95(List(19) { 1L }))
    }

    // FIX-13: cancelled fallback is not a failure and not aired.
    @Test
    fun fallbackCancellationIsSeparate() {
        val cancelled = BreakEvent("b1", 0, "cancelled", true, "OFFLINE_FALLBACK", source = "fallback", endedMs = 5)
        val m = DeliveryMetrics.from(listOf(cancelled))
        assertEquals(0, m.fallback)
        assertEquals(0, m.eligible)
        assertEquals(0, m.failed)
        assertEquals(0, m.unknown)
    }

    // FIX-16: unknown-duration ICY stream breaks on confirmed playback time.
    @Test
    fun icyUnknownDurationUsesTimeSchedule() {
        val icy = TrackInfo("icy_1", "Live", "Web Stream", durationMs = 0, isPlaying = true)
        val cfg =
            com.cavefm.domain.model
                .FormatClockConfig()
        assertFalse(DirectorReducer.due(icy, cfg, null, null))
        assertFalse(DirectorReducer.due(icy, cfg, null, 60_000))
        assertTrue(DirectorReducer.due(icy, cfg, null, DirectorReducer.UNKNOWN_DURATION_BREAK_MS))
    }

    // NEW-14: dedication window [start, end).
    @Test
    fun dedicationWindowGatesEligibility() {
        val item = ShoutoutItem(sender = "a", message = "m", requestedTrackUri = "spotify:track:B", windowStartMs = 100, windowEndMs = 200)
        val trackB = TrackInfo("B", "b", "a")
        assertFalse(DirectorReducer.eligibleMessage(listOf(item), trackB, 99) != null)
        assertTrue(DirectorReducer.eligibleMessage(listOf(item), trackB, 150) != null)
        assertNull(DirectorReducer.eligibleMessage(listOf(item), trackB, 200))
    }

    // NEW-11: weekly show wins over base shift, manual choice and Quiet win over show.
    @Test
    fun weeklyShowPriority() {
        val show = WeeklyShow("Νυχτερινή βάρδια", listOf(5), 22 * 60, 60, "Vex", "LATE")
        val fri23 = ZonedDateTime.of(2026, 12, 25, 23, 0, 0, 0, ZoneId.of("Europe/Athens"))
        assertEquals(show, WeeklyShowScheduler.activeShow(listOf(show), fri23, null, false))
        assertNull(WeeklyShowScheduler.activeShow(listOf(show), fri23, "Echo", false))
        assertNull(WeeklyShowScheduler.activeShow(listOf(show), fri23, null, true))
        val sat01 = ZonedDateTime.of(2026, 12, 26, 1, 0, 0, 0, ZoneId.of("Europe/Athens"))
        assertNull(WeeklyShowScheduler.activeShow(listOf(show), sat01, null, false))
    }

    // NEW-12: column cadence and topic alternation.
    @Test
    fun columnCadenceAndTopics() {
        val tpl = ColumnScheduler.TEMPLATES.first()
        var st = ColumnState()
        repeat(tpl.everyNTracks - 1) { st = ColumnScheduler.onTrack(st) }
        assertFalse(ColumnScheduler.due(st, tpl, false))
        st = ColumnScheduler.onTrack(st)
        assertTrue(ColumnScheduler.due(st, tpl, false))
        assertFalse(ColumnScheduler.due(st, tpl, true))
        val t1 = ColumnScheduler.topicFor(ColumnState(lastTopic = "x"), tpl, listOf("x", "y"))
        assertEquals("y", t1)
        assertEquals("x", ColumnScheduler.topicFor(ColumnState(lastTopic = "x"), tpl, listOf("x")))
    }

    // NEW-19: preview shows zero calls until confirm and unknown cost without price.
    @Test
    fun previewEstimatesWithoutCalls() {
        val e =
            ProductionPreview.estimate(
                missing = 6,
                reusable = 4,
                limitLeftSec = null,
                nightReserveSec = 600,
                localOnly = true,
                pricePerCall = null,
                unit = "€",
            )
        assertEquals(6, e.newTexts)
        assertEquals(6, e.llmCalls)
        assertEquals("άγνωστο κόστος", e.cost)
        assertTrue(e.nightReserveProtected)
    }
}
