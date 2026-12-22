package com.cavefm.music

import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportTest {
    @Test fun spotifyUsesPlayerCommandsAndReadsTheActualModes() =
        runTest {
            val requests = mutableListOf<String>()
            val clock = FakeClock()
            val storage =
                SecureStorage(AesGcmSecretCipher(ByteArray(32)), FakeKeyValueStore()).apply {
                    spotifyAccessToken = "testing"
                    spotifyClientId = "music"
                    spotifyTokenExpiresAtEpochSec = clock.epochMillis() / 1000 + 3600
                }
            var status = 204
            val http =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        assertEquals("Bearer testing", req.header("Authorization"))
                        requests += req.method + " " + req.url.encodedPath +
                            req.url.encodedQuery
                                ?.let { "?" + it }
                                .orEmpty()
                        val read = req.method == "GET"
                        val body = if (read)"""{"shuffle_state":true,"repeat_state":"track","item":{"id":"a"},"is_playing":true}""" else ""
                        Response
                            .Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .message("fixture")
                            .code(if (read)200 else status)
                            .body(body.toResponseBody())
                            .build()
                    }.build()
            val api = SpotifyApiClient(http, SpotifyAuthManager(http, storage, clock), clock = clock)
            val track = requireNotNull(api.state())
            assertEquals(true, track.shuffle)
            assertEquals("track", track.repeatMode)
            for (cmd in listOf(
                PlaybackCommand.PREVIOUS,
                PlaybackCommand.NEXT,
                PlaybackCommand.SHUFFLE_OFF,
                PlaybackCommand.SHUFFLE_ON,
                PlaybackCommand.PAUSE,
                PlaybackCommand.PLAY,
                PlaybackCommand.REPEAT_ONE,
                PlaybackCommand.REPEAT_ALL,
                PlaybackCommand.REPEAT_OFF,
            )) {
                assertTrue(api.control(cmd))
            }
            assertEquals(
                listOf(
                    "GET /v1/me/player",
                    "POST /v1/me/player/previous",
                    "POST /v1/me/player/next",
                    "PUT /v1/me/player/shuffle?state=false",
                    "PUT /v1/me/player/shuffle?state=true",
                    "PUT /v1/me/player/pause",
                    "PUT /v1/me/player/play",
                    "PUT /v1/me/player/repeat?state=track",
                    "PUT /v1/me/player/repeat?state=context",
                    "PUT /v1/me/player/repeat?state=off",
                ),
                requests,
            )
            status = 403
            assertFalse(api.control(PlaybackCommand.NEXT))
            status = 429
            assertFalse(api.control(PlaybackCommand.NEXT))
            assertFalse(api.control(PlaybackCommand.PREVIOUS))
            assertEquals(12, requests.size)
        }

    @Test fun voiceBreakResumesOnlyThePlayerItPaused() =
        runTest {
            var generation = 1L
            var playing = false
            var resumes = 0
            val control = BreakMusicControl({ generation }, { playing }, { resumes++ })
            control.pause()
            control.resume()
            assertEquals(0, resumes)
            playing = true
            control.pause()
            generation++
            control.resume()
            assertEquals(0, resumes)
            control.pause()
            control.resume()
            control.resume()
            assertEquals(1, resumes)
        }

    @Test fun folderShuffleKeepsCurrentTrackAndPlaysTheAdvertisedQueue() =
        runTest {
            val songs = (0..4).map { LocalAudioTrack("uri$it", "Song", "Band", 150000, "audio/mpeg") }
            val store = FakeKeyValueStore()

            fun source() = LocalFolderMusicSource(store, FakeClock(), { true }, { songs })
            val src = source()
            src.selectFolder("tree")
            src.setShuffle(true)
            assertEquals("uri0", src.state()?.id)
            assertEquals(true, src.state()?.shuffle)
            val played = mutableSetOf<String?>()
            repeat(5) {
                played += src.state()?.id
                val next = src.nextInQueue()?.id
                assertEquals(next, src.advanceNext()?.uri)
            }
            assertEquals(5, played.size)
            assertEquals("uri0", src.state()?.id)
            src.advancePrevious()
            assertEquals("uri0", src.nextInQueue()?.id)
            src.setShuffle(false)
            val restored = source()
            assertEquals(src.state()?.id, restored.state()?.id)
            assertEquals(src.nextInQueue()?.id, restored.nextInQueue()?.id)
            src.setRepeatOne(true)
            assertEquals(src.state()?.id, src.nextInQueue()?.id)
            assertEquals("track", src.state()?.repeatMode)
        }
}
