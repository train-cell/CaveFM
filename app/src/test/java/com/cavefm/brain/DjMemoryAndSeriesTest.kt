package com.cavefm.brain

import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjMemoryAndSeriesTest {
    @Test
    fun pronunciationDictionaryTransformsOnlyTtsTextAndLeavesDisplayReadable() {
        val dict =
            TtsPronunciationDictionary(
                mapOf(
                    "Cave FM" to "Κέιβ Εφ Εμ",
                    "ΑΤΤΙΚΗ ΟΔΟΣ" to "Αττική Οδός",
                    "DJ" to "Ντι Τζέι",
                ),
            )
        val display = "Ο DJ στο Cave FM κράζει την ΑΤΤΙΚΗ ΟΔΟΣ."
        val spoken = dict.forTts(display)
        assertEquals("Ο Ντι Τζέι στο Κέιβ Εφ Εμ κράζει την Αττική Οδός.", spoken)
        // Display string itself is never mutated
        assertTrue("Cave FM" in display)
    }

    @Test
    fun motifCooldownCatchesRepeatedTopicAcrossDifferentOpeningsAndIsolatesHandoverNote() {
        val clock = FakeClock()
        val store = FakeKeyValueStore()
        val memory = DjMemoryEngine(store, clock)

        // Two DJs record breaks with completely different first 7 words but same motif ("espresso")
        memory.recordAiredBreak("Static", "Πρωινό ξύπνημα με έναν πανάκριβο espresso στο χέρι", listOf("espresso", "traffic"))
        memory.recordAiredBreak("Vex", "Κανείς δεν αντέχει τέτοιο traffic στην πόλη", listOf("traffic"))

        val staticAvoid = memory.activeAvoidMotifs("Static")
        assertTrue("espresso" in staticAvoid)
        assertTrue("traffic" in staticAvoid)
        val vexAvoid = memory.activeAvoidMotifs("Vex")
        assertFalse("espresso" in vexAvoid)
        assertTrue("traffic" in vexAvoid)

        // Advance past motif cooldown (6 hours) -> expires cleanly
        clock.advanceBy(7 * 3600_000L)
        assertTrue(memory.activeAvoidMotifs("Static").isEmpty())

        // Approved handover note is isolated from automatic memories and consumed once by target shift
        memory.saveApprovedHandoverNote(fromDj = "Vex", toDj = "Echo", note = "Ο Vex άφησε τον ενισχυτή ζεστό.")
        assertNull(memory.consumeHandoverNoteFor("Static"))
        assertEquals("Ο Vex άφησε τον ενισχυτή ζεστό.", memory.consumeHandoverNoteFor("Echo"))
        // Consumed after shift handover
        assertNull(memory.consumeHandoverNoteFor("Echo"))

        // Clearing memory wipes everything cleanly
        memory.recordAiredBreak("Echo", "test", listOf("rain"))
        memory.clearAll()
        assertTrue(memory.activeAvoidMotifs("Echo").isEmpty())
    }

    @Test
    fun voiceSecondsBudgetEnforces30MinRollingCapOnProducedClipsOnly() {
        val clock = FakeClock()
        val budget = VoiceSecondsBudget(clock, maxSecondsPer30Min = 60f)

        assertTrue(budget.canSpeak(25f))
        budget.recordSpoken(25f)
        budget.recordSpoken(25f)
        assertFalse(budget.canSpeak(15f))
        assertTrue(budget.canSpeak(10f))

        // After 31 minutes, older entries age out of rolling 30m window
        clock.advanceBy(31 * 60_000L)
        assertTrue(budget.canSpeak(25f))
    }

    @Test
    fun recurringCallerSeriesUnlocksNextEpisodeOnlyAfterConfirmedPlayback() {
        val clock = FakeClock()
        val store = FakeKeyValueStore()
        val tracker = CallerSeriesTracker(store, clock)

        val ep1 = tracker.nextEpisodeFor("Echo")
        assertNotNull(ep1)
        assertEquals(1, ep1!!.episodeNumber)

        // Failure / not confirmed -> still serves episode 1
        assertEquals(1, tracker.nextEpisodeFor("Echo")!!.episodeNumber)

        // Confirmed playback unlocks episode 2, then 3, then wraps/completes
        tracker.markEpisodeAired("Echo", ep1.episodeNumber)
        val ep2 = tracker.nextEpisodeFor("Echo")
        assertEquals(2, ep2!!.episodeNumber)

        tracker.markEpisodeAired("Echo", 2)
        val ep3 = tracker.nextEpisodeFor("Echo")
        assertEquals(3, ep3!!.episodeNumber)

        tracker.markEpisodeAired("Echo", 3)
        assertNull(tracker.nextEpisodeFor("Echo"))
    }
}
