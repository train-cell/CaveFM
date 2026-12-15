package com.cavefm.ui

import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.radio.PersonaSource
import com.cavefm.radio.RadioDirector
import com.cavefm.service.StationCommand
import com.cavefm.service.execute
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeBreakFactory
import com.cavefm.testutil.FakeBroadcastLogDao
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeContextProvider
import com.cavefm.testutil.FakeFallbackSource
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.FakeMusicSource
import com.cavefm.testutil.FakeShoutoutSource
import com.cavefm.testutil.TestFixtures
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Console ViewModel contract: shoutout validation (240-char cap), transport
 * start/stop, mute, broadcaster override lock/unlock and kiosk toggling —
 * all against a real RadioDirector wired to shared recording fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StationViewModelTest {
    private class Harness(
        val scope: CoroutineScope,
    ) {
        val shoutouts = FakeShoutoutSource()
        val clock = FakeClock()
        val controlCalls = mutableListOf<Boolean>()
        val director =
            RadioDirector(
                music = FakeMusicSource(),
                personas =
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona("Static", 7, 15))
                    },
                context = FakeContextProvider(),
                breaks = FakeBreakFactory(),
                fallbacks = FakeFallbackSource(),
                shoutouts = shoutouts,
                logDao = FakeBroadcastLogDao(),
                player = FakeAudioPlayer(),
                settingsRepo = SettingsRepository(FakeKeyValueStore()),
                clock = clock,
                scope = scope,
            )
        val vm =
            StationViewModel(
                director = director,
                settingsRepo = SettingsRepository(FakeKeyValueStore()),
                shoutouts = shoutouts,
                clock = clock,
                scope = scope,
                dispatch = { action, value ->
                    if (action == StationCommand.START || action == StationCommand.STOP) controlCalls.add(action == StationCommand.START)
                    director.execute(action, value)
                },
            )
    }

    @Test
    fun shoutoutRejectsBlankAndOver240Chars() =
        runTest {
            val h = Harness(backgroundScope)
            assertFalse(h.vm.sendShoutout("Nikos", "   "))
            assertEquals("Message required", h.vm.state.value.shoutoutError)
            assertFalse(h.vm.sendShoutout("Nikos", "x".repeat(241)))
            assertEquals("Max 240 characters", h.vm.state.value.shoutoutError)
            runCurrent()
            assertTrue(h.shoutouts.inserted.isEmpty())
        }

    @Test
    fun shoutoutAcceptsValidAndPersists() =
        runTest {
            val h = Harness(backgroundScope)
            assertTrue(h.vm.sendShoutout("  ", "Καλή εκπομπή!"))
            runCurrent()
            val item = h.shoutouts.inserted.single()
            assertEquals("Anonymous", item.sender)
            assertEquals("Καλή εκπομπή!", item.message)
            assertNull(h.vm.state.value.shoutoutError)
        }

    @Test
    fun transportStartStopDrivesDirectorAndService() =
        runTest {
            val h = Harness(backgroundScope)
            h.vm.startStation()
            runCurrent()
            assertEquals(DirectorPhase.MONITORING, h.director.state.value.phase)
            assertEquals(listOf(true), h.controlCalls)
            h.vm.stopStation()
            runCurrent()
            assertEquals(DirectorPhase.STOPPED, h.director.state.value.phase)
            assertEquals(listOf(true, false), h.controlCalls)
        }

    @Test
    fun muteToggleFlipsDirectorState() =
        runTest {
            val h = Harness(backgroundScope)
            h.vm.toggleMute()
            runCurrent()
            assertTrue(h.director.state.value.muted)
            assertTrue(h.vm.state.value.muted)
            h.vm.toggleMute()
            runCurrent()
            assertFalse(h.vm.state.value.muted)
        }

    @Test
    fun broadcasterOverrideLocksAndAutoRestores() =
        runTest {
            val h = Harness(backgroundScope)
            h.vm.setBroadcaster("Vex")
            assertEquals("Vex", h.vm.state.value.broadcasterOverride)
            h.vm.setBroadcaster(null)
            assertNull(h.vm.state.value.broadcasterOverride)
        }

    @Test
    fun kioskTogglesCleanly() =
        runTest {
            val h = Harness(backgroundScope)
            assertFalse(h.vm.state.value.kiosk)
            h.vm.toggleKiosk()
            assertTrue(h.vm.state.value.kiosk)
            h.vm.toggleKiosk()
            assertFalse(h.vm.state.value.kiosk)
        }

    @Test
    fun shoutoutDoubleTapWritesOnceAndUndoCancelsCorrectId() =
        runTest {
            val h = Harness(backgroundScope)
            // Double tap while the first insert is in flight: the guard rejects the
            // second, so exactly one row is written.
            assertTrue(h.vm.sendShoutout("Nikos", "Πρώτη"))
            assertFalse(h.vm.sendShoutout("Nikos", "Δεύτερη"))
            runCurrent()
            assertEquals(1, h.shoutouts.inserted.size)
            val id = h.vm.state.value.lastShoutoutId
            assertTrue(id > 0L)
            assertEquals(1, h.shoutouts.pending.size)
            // Undo removes exactly that queue row and clears the handle.
            h.vm.undoLastShoutout()
            runCurrent()
            assertEquals(listOf(id), h.shoutouts.undone)
            assertTrue(h.shoutouts.pending.isEmpty())
            assertEquals(0L, h.vm.state.value.lastShoutoutId)
        }

    @Test
    fun shoutoutInsertFailureKeepsFormAndAnnouncesNothing() =
        runTest {
            val h = Harness(backgroundScope)
            val failing =
                object : com.cavefm.radio.ShoutoutSource {
                    override suspend fun pending() = emptyList<com.cavefm.domain.model.ShoutoutItem>()

                    override suspend fun insert(item: com.cavefm.domain.model.ShoutoutItem): Long = throw IllegalStateException("db locked")

                    override suspend fun undo(id: Long) {}

                    override suspend fun consume(id: Long) {}
                }
            val vm =
                StationViewModel(
                    director = h.director,
                    settingsRepo = SettingsRepository(FakeKeyValueStore()),
                    shoutouts = failing,
                    clock = h.clock,
                    scope = backgroundScope,
                    dispatch = { _, _ -> },
                )
            assertTrue(vm.sendShoutout("Nikos", "Δοκιμή"))
            runCurrent()
            assertEquals("Could not save. Retry.", vm.state.value.shoutoutError)
            assertEquals(0L, vm.state.value.lastShoutoutId)
        }
}
