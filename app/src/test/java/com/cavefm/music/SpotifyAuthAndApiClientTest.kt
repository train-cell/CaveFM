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
    fun authUrlCarriesS256ChallengeAndClientId() {
        storage.spotifyClientId = "client123"
        val url = auth(server.url("/token").toString()).authUrl("state42")
        assertTrue(url.contains("client_id=client123"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge="))
        assertTrue(url.contains("state=state42"))
        assertTrue(url.contains("response_type=code"))
    }

    @Test
    fun exchangeCodeSendsVerifierInFormBody() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"a1","expires_in":3600,"refresh_token":"r1"}"""))
            val auth = auth(server.url("/token").toString())
            val ok = auth.exchangeCode("code99")
            assertTrue(ok)
            val recorded = server.takeRequest()
            val body = recorded.body.readUtf8()
            assertTrue(body.contains("grant_type=authorization_code"))
            assertTrue(body.contains("code=code99"))
            assertTrue(body.contains("code_verifier=${auth.pendingVerifier}"))
            assertEquals("a1", storage.spotifyAccessToken)
            assertEquals("r1", storage.spotifyRefreshToken)
        }

    @Test
    fun concurrentExpiredTokenTriggersExactlyOneRefresh() =
        runTest {
            seedValidToken(expiresInSec = 5) // inside the 60s refresh margin -> expired
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"a2","expires_in":3600}"""))
            val auth = auth(server.url("/token").toString())
            val results =
                coroutineScope {
                    (1..5).map { async { auth.ensureValidToken() } }.awaitAll()
                }
            assertEquals(1, server.requestCount)
            assertTrue(results.all { it == "a2" })
            assertEquals("a2", storage.spotifyAccessToken)
        }

    @Test
    fun validTokenIsReusedWithoutHttp() =
        runTest {
            seedValidToken(expiresInSec = 3600)
            val auth = auth(server.url("/token").toString())
            assertEquals("access_tok", auth.ensureValidToken())
            assertEquals(0, server.requestCount)
        }

    private fun apiClient(): SpotifyApiClient {
        seedValidToken()
        return SpotifyApiClient(http, auth(server.url("/token").toString()), baseUrl = server.url("/v1").toString())
    }

    @Test
    fun playbackState204ReturnsNull() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(204))
            assertNull(apiClient().state())
        }

    @Test
    fun rateLimited429ReturnsNullWithoutCrash() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
            assertNull(apiClient().state())
        }

    @Test
    fun parsesPlaybackStateQueueAndPlaylists() =
        runTest {
            val client = apiClient()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"is_playing":true,"progress_ms":60000,"item":{"id":"tr1","name":"Song","artists":[{"name":"Art"}],"duration_ms":200000,"album":{"images":[{"url":"http://art"}]}}}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"queue":[{"id":"tr2","name":"Next","artists":[{"name":"B"}],"duration_ms":180000}]}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"items":[{"id":"pl1","name":"Cave","owners":[{"display_name":"me"}],"tracks":{"total":42},"uri":"spotify:playlist:pl1","images":[{"url":"http://cover"}]}]}""",
                ),
            )
            val state = client.state()
            assertNotNull(state)
            assertEquals("tr1", state!!.id)
            assertTrue(state.isPlaying)
            assertEquals(0.3f, state.progressRatio, 0.01f)
            val next = client.nextInQueue()
            assertEquals("tr2", next?.id)
            val playlists = client.playlists()
            assertEquals(1, playlists.size)
            assertEquals("Cave", playlists[0].name)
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
}
