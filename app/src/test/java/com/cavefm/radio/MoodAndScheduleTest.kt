package com.cavefm.radio

import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MoodAndScheduleTest {
    @Test fun undoOnlyRevertsMoodFieldsAndPreservesLaterOperatorChanges() {
        val original = StationSettings()
        val reducer = MoodMacroReducer()
        val changed = reducer.apply(original, StationMoodPreset.SAVAGE_ROAST)
        val edited = changed.copy(stationName = "Night", audio = changed.audio.copy(voiceGainDb = 3f), edginess = 6)
        val restored = reducer.undo(edited)
        assertEquals(original.copy(stationName = "Night", audio = original.audio.copy(voiceGainDb = 3f), edginess = 6), restored)
        assertEquals(restored, reducer.undo(restored))
    }

    @Test fun applyingSamePresetRepairsModifiedSkitFrequency() {
        val reducer = MoodMacroReducer()
        val mood = StationMoodPreset.SAVAGE_ROAST
        val changed = reducer.apply(StationSettings(), mood)
        val edited = changed.copy(formatClock = changed.formatClock.copy(skitEveryNTracks = 99))
        assertEquals(changed, reducer.apply(edited, mood))
    }

    @Test
    fun moodPresetsApplyAtomicallyPreserveCustomPromptAreIdempotentAndSupportUndo() {
        val original =
            StationSettings(
                edginess = 7,
                customSystemPrompt = "Always mention my cat Milo.",
            )
        val reducer = MoodMacroReducer()
        val savage = reducer.apply(original, StationMoodPreset.SAVAGE_ROAST)
        assertEquals(10, savage.edginess)
        assertEquals(2, savage.formatClock.djBreakMinTracks)
        assertEquals(3, savage.formatClock.djBreakMaxTracks)
        assertEquals("Always mention my cat Milo.", savage.customSystemPrompt)
        assertEquals(StationMoodPreset.SAVAGE_ROAST.name, savage.activeMoodPreset)

        // Repeating the same preset does not duplicate overlay or lose undo snapshot
        val repeated = reducer.apply(savage, StationMoodPreset.SAVAGE_ROAST)
        assertEquals(savage, repeated)
        assertEquals("Always mention my cat Milo.", repeated.customSystemPrompt)

        // Switching to Insomnia 3AM sets LATE_NIGHT_INTIMATE FX and slow cadence
        val insomnia = reducer.apply(repeated, StationMoodPreset.INSOMNIA_3AM)
        assertEquals(FxPreset.LATE_NIGHT_INTIMATE, insomnia.audio.defaultFxPreset)
        assertTrue(insomnia.formatClock.djBreakMinTracks >= 5)

        // Undo restores the exact previous settings before the last mood change
        val undone = reducer.undo(insomnia)
        assertEquals(savage, undone)
        assertEquals(5, StationMoodPreset.entries.size)
    }

    @Test
    fun sleepTimerQuietHoursAndMorningWakeupRespectDstMidnightAndSingleDailyTrigger() {
        val zone = ZoneId.of("Europe/Athens")
        val start = ZonedDateTime.parse("2026-12-14T02:15:00+02:00[Europe/Athens]").toInstant().toEpochMilli()
        val clock = FakeClock(startEpochMs = start)
        val store = FakeKeyValueStore()
        val scheduler = BroadcastScheduleController(store, clock, zone)
        val settings =
            StationSettings(
                timezone = "Europe/Athens",
                quietHoursEnabled = true,
                quietStartHour = 2,
                quietStartMinute = 30,
                quietEndHour = 8,
                quietEndMinute = 0,
                morningWakeupEnabled = true,
                morningWakeupHour = 8,
                morningWakeupMinute = 30,
            )

        // Sleep / music-only timer (15m) suppresses voice cleanly without queuing backlog
        assertFalse(scheduler.isVoiceSuppressed(settings))
        scheduler.startMusicOnly(minutes = 15)
        assertTrue(scheduler.isVoiceSuppressed(settings))
        assertTrue(scheduler.musicOnlyRemainingSec() in 899..900)
        scheduler.cancelMusicOnly()
        assertFalse(scheduler.isVoiceSuppressed(settings))

        // At 02:30 -> Quiet Hours active until 08:00
        clock.advanceBy(15 * 60_000L) // 02:30
        assertTrue(scheduler.isQuietHours(settings))
        assertTrue(scheduler.isVoiceSuppressed(settings))

        // At 08:01 -> Quiet Hours ended
        clock.advanceBy(5 * 3600_000L + 31 * 60_000L) // 08:01
        assertFalse(scheduler.isQuietHours(settings))
        assertFalse(scheduler.shouldTriggerMorningWakeup(settings))

        // At 08:30 -> Morning Wake-Up Drop fires ONCE for the calendar day (survives restart!)
        clock.advanceBy(29 * 60_000L) // 08:30
        assertTrue(scheduler.shouldTriggerMorningWakeup(settings))
        scheduler.markMorningWakeupFired()
        assertFalse(scheduler.shouldTriggerMorningWakeup(settings))

        val restarted = BroadcastScheduleController(store, clock, zone)
        assertFalse(restarted.shouldTriggerMorningWakeup(settings))

        // Next day 08:30 -> fires again
        clock.advanceBy(24 * 3600_000L)
        assertTrue(restarted.shouldTriggerMorningWakeup(settings))
    }
}
