package com.cavefm.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.SpotifyLibrary
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeShoutoutSource
import com.cavefm.testutil.TestFixtures
import com.cavefm.ui.screens.PlaylistsScreen
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.PlaylistsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Library-screen parity: connect, play, assign, liked playback and dedication flow. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-mdpi")
class PlaylistsParityTest {
    @get:Rule val compose = createComposeRule()

    private class FakeLibrary : SpotifyLibrary {
        override var lastError: String? = null

        override suspend fun playlists() = listOf(SpotifyPlaylist("p1", "Night Synth", "User", 42, "spotify:playlist:p1", null))

        override suspend fun likedTracks(limit: Int) = listOf(TestFixtures.track(id = "t1", name = "Nightcall", artist = "Kavinsky"))

        override suspend fun queue(uri: String) = true

        override suspend fun searchChecked(query: String) = listOf(TestFixtures.track(id = "t2", name = "Found Track", artist = "X"))
    }

    private val playlist = SpotifyPlaylist("p1", "Night Synth", "User", 42, "spotify:playlist:p1", null)
    private val dj = TestFixtures.persona("Echo", 23, 7)
    private val shoutouts = FakeShoutoutSource()
    private val vm = PlaylistsViewModel(FakeLibrary(), shoutouts, FakeClock())

    private fun render(
        connected: Boolean,
        onConnect: () -> Unit = {},
        onPlayPlaylist: (SpotifyPlaylist) -> Unit = {},
        onPlayTracks: (List<TrackInfo>) -> Unit = {},
        onAssign: (com.cavefm.domain.model.DjPersona, SpotifyPlaylist) -> Unit = { _, _ -> },
    ) {
        compose.setContent {
            CaveFmTheme {
                PlaylistsScreen(
                    vm = vm,
                    currentTrack = null,
                    spotifyConnected = connected,
                    authGeneration = 1L,
                    personas = listOf(dj),
                    onConnectSpotify = onConnect,
                    onPlayPlaylist = onPlayPlaylist,
                    onPlayTracks = onPlayTracks,
                    onAssign = onAssign,
                )
            }
        }
    }

    @Test
    fun disconnectedScreenFiresConnectSpotify() {
        var connects = 0
        render(connected = false, onConnect = { connects++ })
        compose.onNodeWithText("Connect Spotify").press()
        assertEquals(1, connects)
    }

    @Test
    fun connectedScreenFiresPlayAssignLikedAndDedicateWithCorrectArguments() {
        var played: SpotifyPlaylist? = null
        var assigned: Pair<String, String>? = null
        var playedLiked: List<TrackInfo>? = null
        vm.connection(true, 1L)
        compose.waitUntil(5_000) {
            vm.state.value.playlists
                .isNotEmpty()
        }
        render(
            connected = true,
            onPlayPlaylist = { played = it },
            onPlayTracks = { playedLiked = it },
            onAssign = { p, pl -> assigned = p.name to pl.uri },
        )

        compose.onNodeWithContentDescription("Play playlist").press()
        assertEquals("spotify:playlist:p1", played?.uri)

        compose.onNodeWithText("Assign to shift").press()
        compose.waitForIdle()
        compose.onAllNodesWithText("Echo").onFirst().press()
        assertEquals("Echo" to "spotify:playlist:p1", assigned)

        compose.onNodeWithText("♥ Liked Songs · 1").press()
        compose.onNodeWithText("♥ Play Liked Songs (1)").press()
        assertEquals(listOf("t1"), playedLiked?.map { it.id })

        // Search + dedicate: queue succeeds and the dedication row carries the track URI.
        compose.onNodeWithText("♥ Liked Songs · 1").press()
        compose
            .onNodeWithText("Search & dedicate a track")
            .performScrollTo()
            .performTextReplacement("found")
        compose.onNodeWithText("Go").press()
        compose.waitUntil(5_000) {
            vm.state.value.results
                .isNotEmpty()
        }
        compose.onNodeWithText("+ Queue & dedicate · Found Track — X").press()
        compose.waitUntil(5_000) { vm.state.value.message != null }
        assertEquals("Queued · Found Track — X", vm.state.value.message)
        assertEquals(1, shoutouts.inserted.size)
        assertEquals("spotify:track:t2", shoutouts.inserted.single().requestedTrackUri)
        assertTrue(
            shoutouts.inserted
                .single()
                .message
                .contains("Found Track"),
        )
    }
}
