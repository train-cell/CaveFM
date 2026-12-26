package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.StationSettings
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
import com.cavefm.ui.screens.BroadcasterEditorDialog
import com.cavefm.ui.screens.LikedTrackRow
import com.cavefm.ui.screens.OnAirScreen
import com.cavefm.ui.screens.PlaylistCard
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Internal helper: invokes the semantics OnClick action directly. */
internal fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class ConsoleParityGapsTest {
    @get:Rule val compose = createComposeRule()

    private class Harness {
        val shoutouts = FakeShoutoutSource()
        val clock = FakeClock()
        val commands = mutableListOf<StationCommand>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val director =
            RadioDirector(
                music = FakeMusicSource(),
                personas =
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona("Echo", 23, 7))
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
                    commands.add(action)
                    director.execute(action, value)
                },
            )
    }

    private fun renderAir(
        h: Harness,
        onOpenSpotify: () -> Unit = {},
    ) {
        compose.setContent {
            CaveFmTheme {
                OnAirScreen(
                    vm = h.vm,
                    rmsLevel = MutableSharedFlow(),
                    personas = listOf(TestFixtures.persona("Echo", 23, 7)),
                    btSpeakerName = null,
                    settings = StationSettings(),
                    connected = false,
                    pendingShoutouts = 0,
                    onOpenSpotify = onOpenSpotify,
                    onSetup = {},
                )
            }
        }
    }

    @Test
    fun onAirTransportMuteKioskAndSpotifyCallbacksFireWithCorrectArguments() {
        val h = Harness()
        var spotifyOpens = 0
        renderAir(h) { spotifyOpens++ }

        compose.onNodeWithText("Start station").press()
        assertEquals(listOf(StationCommand.START), h.commands)
        assertEquals(DirectorPhase.MONITORING, h.vm.state.value.phase)

        compose.onNodeWithText("Mute voice").press()
        assertEquals(listOf(StationCommand.START, StationCommand.TOGGLE_MUTE), h.commands)
        assertTrue(h.vm.state.value.muted)
        compose.onNodeWithText("Enable voice").press()
        assertFalse(h.vm.state.value.muted)

        // No track yet: the Open Spotify chip is the only related action.
        compose.onNodeWithText("Open Spotify").press()
        assertEquals(1, spotifyOpens)

        compose.onNodeWithContentDescription("Kiosk").press()
        assertTrue(h.vm.state.value.kiosk)
        // Reveal controls first (they auto-hide after 6 s), then exit.
        compose.onNodeWithText("CAVE FM 108.8").performClick()
        compose.onNodeWithText("Exit kiosk").press()
        assertFalse(h.vm.state.value.kiosk)

        compose.onNodeWithText("Stop station").press()
        assertEquals(StationCommand.STOP, h.commands.last())
        assertEquals(DirectorPhase.STOPPED, h.vm.state.value.phase)
    }

    @Test
    fun studioDeckPadsAndShoutoutSheetDriveDirectorAndQueue() {
        val h = Harness()
        renderAir(h)
        compose.onNodeWithText("Start station").press()
        compose.onNodeWithText("Console").press()

        compose.onNodeWithText("Force break").press()
        compose.onNodeWithText("Stinger").press()
        compose.onNodeWithText("Skit").press()
        assertEquals(
            listOf(StationCommand.START, StationCommand.FORCE_BREAK, StationCommand.DROP_STINGER, StationCommand.SKIT),
            h.commands,
        )

        compose.onNodeWithText("Shoutout").press()
        compose.onNodeWithText("From").performScrollTo().performTextReplacement("Nikos")
        compose.onNodeWithText("Message  0/240").performScrollTo().performTextReplacement("Κράξε τη μέρα!")
        compose.onNodeWithText("Add to queue").assertIsEnabled().press()
        compose.waitForIdle()
        assertEquals(1, h.shoutouts.inserted.size)
        assertEquals(
            "Nikos",
            h.shoutouts.inserted
                .single()
                .sender,
        )
        assertEquals(
            "Κράξε τη μέρα!",
            h.shoutouts.inserted
                .single()
                .message,
        )

        // The sheet closed on success; reopen it to reach Undo.
        compose.onNodeWithText("Shoutout").press()
        compose.onNodeWithText("Undo").press()
        assertEquals(listOf(1L), h.shoutouts.undone)
        assertEquals(0L, h.vm.state.value.lastShoutoutId)
    }

    @Test
    fun broadcasterStripLocksOverrideAndKioskDoubleTapExits() {
        val h = Harness()
        renderAir(h)
        compose.onNodeWithText("Console").press()
        compose.onNodeWithText("Echo").press()
        assertEquals("Echo", h.vm.state.value.broadcasterOverride)
        assertEquals(StationCommand.BROADCASTER, h.commands.last())

        compose.onNodeWithContentDescription("Kiosk").press()
        assertTrue(h.vm.state.value.kiosk)
        // Double tap on the stage exits the kiosk (single tap only reveals controls).
        compose.onNodeWithText("CAVE FM 108.8").performClick()
        compose.onNodeWithText("CAVE FM 108.8").performClick()
        assertFalse(h.vm.state.value.kiosk)
    }

    @Test
    fun routeLossShowsConfirmDialogAndResumeClearsIt() {
        val h = Harness()
        h.director.setOutputLost(true)
        renderAir(h)
        compose.onNodeWithText("Use current audio output").press()
        compose.onNodeWithText("Resume").press()
        assertFalse(h.vm.state.value.outputLost)
        assertEquals(StationCommand.CONFIRM_OUTPUT, h.commands.last())
    }

    @Test
    fun broadcasterEditorSavesAndDismisses() {
        var saved: DjPersona? = null
        var dismissed = 0
        val echo = TestFixtures.persona("Echo", 23, 7).copy(id = 5, isDefault = false)
        compose.setContent {
            CaveFmTheme {
                BroadcasterEditorDialog(
                    initial = null,
                    personas = listOf(echo),
                    onAudition = {},
                    auditioning = false,
                    auditionResult = null,
                    onDismiss = { dismissed++ },
                    onSave = { saved = it },
                    onDelete = {},
                )
            }
        }
        compose.onNodeWithText("DJ Name").performScrollTo().performTextReplacement("Test DJ")
        compose.onNodeWithText("Save").assertIsEnabled().press()
        compose.waitForIdle()
        // Gaps in the 24 h map trigger the guard before the save lands.
        compose.onNodeWithText("Keep schedule gaps or overlaps?").assertExists()
        compose.onNodeWithText("Save anyway").press()
        compose.waitForIdle()
        assertEquals("Test DJ", saved?.name)
        assertEquals(7, saved?.startHour)

        compose.onNodeWithText("Cancel").press()
        assertEquals(1, dismissed)
    }

    @Test
    fun broadcasterEditorDeletesWithConfirmation() {
        var deleted: DjPersona? = null
        val echo = TestFixtures.persona("Echo", 23, 7).copy(id = 5, isDefault = false)
        compose.setContent {
            CaveFmTheme {
                BroadcasterEditorDialog(
                    initial = echo,
                    personas = listOf(echo),
                    onAudition = {},
                    auditioning = false,
                    auditionResult = null,
                    onDismiss = {},
                    onSave = {},
                    onDelete = { deleted = it },
                )
            }
        }
        compose.onNodeWithText("Delete").press()
        compose.onNodeWithText("Delete Echo?").assertExists()
        compose.onAllNodesWithText("Delete").onLast().press()
        assertEquals("Echo", deleted?.name)
    }

    @Test
    fun playlistCardsFirePlayAlongsideAssignAndDedicate() {
        var played: String? = null
        var playedTrack: String? = null
        val pl = SpotifyPlaylist("p1", "Night Synth", "User", 42, "spotify:playlist:p1", null)
        val dj = TestFixtures.persona("Echo", 23, 7)
        val track = TestFixtures.track(id = "t9", name = "Late Bus", artist = "Athens Synth")
        compose.setContent {
            CaveFmTheme {
                androidx.compose.foundation.layout.Column {
                    PlaylistCard(pl, listOf(dj), onPlay = { played = it.name }, onAssign = { _, _ -> })
                    LikedTrackRow(track, onPlay = { playedTrack = track.id }, onDedicate = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Play playlist").press()
        assertEquals("Night Synth", played)
        compose.onNodeWithContentDescription("Play track").press()
        assertEquals("t9", playedTrack)
    }
}
