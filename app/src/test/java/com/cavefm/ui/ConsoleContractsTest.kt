package com.cavefm.ui

import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.viewmodel.Dedication
import com.cavefm.ui.viewmodel.DedicationResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleContractsTest {
    @Test fun failedQueueNeverAddsAMessageAndRetryWillNotQueueTwice() =
        runTest {
            var attempts = 0
            var inserted = 0
            val dedicate = Dedication<String>({ ++attempts > 1 }, { if (++inserted < 2)error("full") })
            assertEquals(DedicationResult.REJECTED, dedicate.send("one"))
            assertEquals(0, inserted)
            assertEquals(DedicationResult.STORAGE_ERROR, dedicate.send("one"))
            assertEquals(DedicationResult.CONFIRMED, dedicate.send("one"))
            assertEquals(2, attempts)
        }

    @Test fun scheduleMapsMidnightAndInvalidEdits() {
        val shift = DjPersona(name = "Echo", startHour = 23, endHour = 7)
        val all = listOf(shift, DjPersona(name = "Static"), DjPersona(name = "Vex", startHour = 15, endHour = 23))
        assertTrue(shiftMap(all).all { it.size == 1 })
        assertEquals("Static", shiftMap(all)[7].single().name)
        assertEquals(2, shiftMap(all + shift)[0].size)
        assertEquals(0, shiftMap(all.drop(1))[23].size)
        assertFalse(validShift(shift.copy(startHour = 7)))
    }

    @Test fun importPreviewNeverTouchesCurrentStation() {
        val repo = SettingsRepository(FakeKeyValueStore())
        val before = repo.settings.value
        val alternate = StationSettings(city = "London", language = com.cavefm.domain.model.LanguageMode.EN)
        val changes = repo.diff(alternate)
        assertEquals(setOf("city", "language"), changes.keys)
        assertEquals(before, repo.settings.value)
        assertEquals(emptySet<String>(), repo.diff(before).keys)
    }
}
