package com.cavefm.radio

import com.cavefm.brain.CallerSeriesTracker
import com.cavefm.brain.DjMemoryEngine
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ContinuityTest {
    @Test fun shiftUsesActualPreviousVoiceAndDebatesWaitForABridge() {
        val store = FakeKeyValueStore()
        val clock = FakeClock()
        val c =
            StationContinuity(DjMemoryEngine(store, clock), CallerSeriesTracker(store, clock), HourlyDebateScheduler(store, clock), clock)
        val current = DjPersona(name = "Static", voiceName = "Charon")
        val prev = DjPersona(name = "Echo", voiceName = "Kore")
        val roster = listOf(prev, current)
        val settings = StationSettings(debateEnabled = true)
        val shift = c.plan(SegmentType.SHIFT_HANDOVER, current, prev.name, roster, settings)
        assertEquals("Kore", shift.secondVoice)
        assertFalse(shift.debate)
        assertFalse(c.plan(SegmentType.LISTENER_SHOUTOUT, current, null, roster, settings).debate)
    }
}
