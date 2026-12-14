package com.cavefm.music

import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.SecureRandom

class SpotifyAuthAndApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var storage: SecureStorage
    private lateinit var clock: FakeClock
    private lateinit var http: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        storage = SecureStorage(AesGcmSecretCipher(key), FakeKeyValueStore())
        clock = FakeClock()
        http = OkHttpClient()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun auth(tokenUrl: String) = SpotifyAuthManager(http, storage, clock, tokenUrl = tokenUrl)

    private fun seedValidToken(expiresInSec: Long = 3600) {
        storage.spotifyClientId = "client123"
        storage.spotifyAccessToken = "access_tok"
        storage.spotifyRefreshToken = "refresh_tok"
        storage.spotifyTokenExpiresAtEpochSec = clock.epochMillis() / 1000 + expiresInSec
    }

    @Test
    fun pkceChallengeMatchesRfc7636TestVector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challengeFrom(verifier))
    }

    @Test
    fun authUrlCarriesS256ChallengeAndVerifiesCsrfState() {
        storage.spotifyClientId = "client123"
        val mgr = auth(server.url("/token").toString())
        val url = mgr.authUrl("state42")
        assertTrue(url.contains("client_id=client123"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("state=state42"))
        assertTrue(mgr.verifyState("state42"))
        assertFalse(mgr.verifyState("wrong_state"))
    }

    @Test
    fun exchangeCodeSendsVerifierAndRefreshSendsClientIdOnceUnderConcurrency() =
        runTest {
            storage.spotifyClientId = "client123"
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"a1","expires_in":3600,"refresh_token":"r1"}"""))
            val mgr = auth(server.url("/token").toString())
            assertTrue(mgr.exchangeCode("code99"))
            val exchangeBody = server.takeRequest().body.readUtf8()
            assertTrue(exchangeBody.contains("code_verifier=${mgr.pendingVerifier}"))
            assertTrue(mgr.isConnected())

            // Expire token and fire 8 concurrent calls -> exactly 1 refresh POST carrying client_id.
            storage.spotifyTokenExpiresAtEpochSec = clock.epochMillis() / 1000 + 5
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"a2","expires_in":3600}"""))
            val results = coroutineScope { (1..8).map { async { mgr.ensureValidToken() } }.awaitAll() }
            assertEquals(2, server.requestCount) // 1 exchange + 1 refresh
            val refreshBody = server.takeRequest().body.readUtf8()
            assertTrue("PKCE refresh must include client_id", refreshBody.contains("client_id=client123"))
            assertTrue(results.all { it == "a2" })
        }

    private fun apiClient(): SpotifyApiClient {
        seedValidToken()
        return SpotifyApiClient(http, auth(server.url("/token").toString()), server.url("/v1").toString(), clock)
    }

    @Test
    fun handles204NonTrackAnd429RetryAfterBackoff() =
        runTest {
            val client = apiClient()
            server.enqueue(MockResponse().setResponseCode(204))
            assertNull(client.state())

            // Podcast episode must be ignored so DJ never talks over podcasts.
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"is_playing":true,"currently_playing_type":"episode","item":{"id":"ep1","name":"Pod"}}""",
                ),
            )
            assertNull(client.state())

            // 429 Retry-After pauses polling during backoff window.
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "10"))
            assertNull(client.state())
            val countAfter429 = server.requestCount
            assertNull(client.state()) // skipped without hitting network during backoff
            assertEquals(countAfter429, server.requestCount)
            clock.advanceBy(12_000L)
            server.enqueue(MockResponse().setResponseCode(204))
            client.state()
            assertEquals(countAfter429 + 1, server.requestCount)
        }

    @Test
    fun parsesPlaybackStateQueueAndStandardOwnerPlaylists() =
        runTest {
            val client = apiClient()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"is_playing":true,"currently_playing_type":"track","progress_ms":60000,"item":{"id":"tr1","name":"Song","artists":[{"name":"Art"}],"duration_ms":200000,"album":{"images":[{"url":"http://art"}]}}}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"queue":[{"id":"tr2","name":"Next","artists":[{"name":"B"}],"duration_ms":180000}]}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"items":[{"id":"pl1","name":"Cave","owner":{"display_name":"CaveHost"},"tracks":{"total":42},"uri":"spotify:playlist:pl1","images":[{"url":"http://cover"}]}]}""",
                ),
            )
            val state = client.state()
            assertNotNull(state)
            assertEquals("tr1", state!!.id)
            assertEquals(0.3f, state.progressRatio, 0.01f)
            assertEquals("tr2", client.nextInQueue()?.id)
            val playlists = client.playlists()
            assertEquals(1, playlists.size)
            assertEquals("CaveHost", playlists[0].owner)
            assertEquals(42, playlists[0].trackCount)
        }

    @Test
    fun neverTouchesDeprecated2026Endpoints() =
        runTest {
            val client = apiClient()
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[]}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"tracks":{"items":[]}}"""))
            client.state()
            client.nextInQueue()
            client.playlists()
            client.search("nightcall")
            val paths = (1..server.requestCount).map { server.takeRequest().path.orEmpty() }
            assertEquals(4, paths.size)
            paths.forEach { path ->
                assertFalse("deprecated endpoint hit: $path", path.contains("audio-features"))
                assertFalse("deprecated endpoint hit: $path", path.contains("recommendations"))
                assertFalse("deprecated endpoint hit: $path", path.contains("top-tracks"))
            }
        }

    @Test
    fun pkceStateAndConnectedFlowSurviveProcessRecreationAndInvalidGrant() =
        runTest {
            storage.spotifyClientId = "cid_live"
            val firstAuth = SpotifyAuthManager(http, storage, clock, server.url("/api/token").toString())
            assertFalse(firstAuth.connected.value)
            firstAuth.authUrl(state = "csrf_999")
            val savedVerifier = firstAuth.pendingVerifier

            // Simulate process death: brand new SpotifyAuthManager over the same SecureStorage.
            val recreated = SpotifyAuthManager(http, storage, clock, server.url("/api/token").toString())
            assertTrue(recreated.verifyState("csrf_999"))
            assertFalse(recreated.verifyState("wrong_state"))

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"tok_new","refresh_token":"ref_new","expires_in":3600}"""),
            )
            assertEquals(0L, recreated.authGeneration.value)
            assertTrue(recreated.exchangeCode("auth_code_123"))
            assertEquals(1L, recreated.authGeneration.value)
            assertTrue(recreated.connected.value)
            assertFalse(recreated.reauthRequired.value)
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("code_verifier=$savedVerifier"))

            // Invalid grant clears tokens and raises reauthRequired.
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}"""))
            assertFalse(recreated.refresh())
            assertFalse(recreated.connected.value)
            assertTrue(recreated.reauthRequired.value)
        }

    @Test
    fun authUrlRejectsBlankClientIdAndStripsWhitespace() {
        val emptyAuth = SpotifyAuthManager(http, storage, clock, server.url("/api/token").toString())
        val failed = runCatching { emptyAuth.authUrl(state = "s1") }.isFailure
        assertTrue("authUrl must reject blank clientId", failed)

        storage.spotifyClientId = "  abcd1234ef56\n "
        val url = emptyAuth.authUrl(state = "s2")
        assertTrue(url.contains("client_id=abcd1234ef56&"))
        assertTrue(url.contains("redirect_uri=cavefm%3A%2F%2Fspotify-callback"))
        assertTrue(url.contains("show_dialog=true"))

        val inAppUrl = emptyAuth.inAppAuthUrl(state = "s3")
        assertTrue(inAppUrl.startsWith("https://accounts.spotify.com/inapp-authorize?"))
        assertTrue(inAppUrl.contains("client_id=abcd1234ef56&"))
        assertTrue(inAppUrl.contains("code_challenge_method=S256"))
        assertTrue(emptyAuth.verifyState("s3"))
    }

    @Test
    fun lastErrorCapturesOAuthFailureReasonAndClearsOnDisconnect() =
        runTest {
            storage.spotifyClientId = "cid_err"
            val mgr = auth(server.url("/token").toString())
            server.enqueue(
                MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant","error_description":"Code expired"}"""),
            )
            assertFalse(mgr.exchangeCode("bad_code"))
            assertEquals("HTTP 400: invalid_grant — Code expired", mgr.lastError.value)
            mgr.disconnect()
            assertNull(mgr.lastError.value)
        }

    @Test
    fun playlistsHandleJsonNull2026ItemsFieldPaginationAndLikedTracks() =
        runTest {
            val client = apiClient()
            val nextUrl = server.url("/v1/me/playlists?limit=50&offset=50").toString()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"items":[null,{"id":"p1","name":"Greek Night","uri":"spotify:playlist:p1","owner":{"display_name":"CaveHost"},"items":{"total":22},"images":[]}],"next":"$nextUrl"}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"items":[{"id":"p2","name":"Page Two","uri":"spotify:playlist:p2","owner":{"display_name":"CaveHost"},"tracks":{"total":10},"images":[]}],"next":null}""",
                ),
            )
            val playlists = client.playlists()
            assertEquals(2, playlists.size)
            assertEquals(22, playlists[0].trackCount)
            assertEquals("Page Two", playlists[1].name)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"items":[{"track":{"id":"l1","name":"Nightcall","duration_ms":258000,"artists":[{"name":"Kavinsky"}],"album":{"images":[]}}}]}""",
                ),
            )
            val liked = client.likedTracks()
            assertEquals(1, liked.size)
            assertEquals("l1", liked[0].id)
        }
}
