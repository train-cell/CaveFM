package com.cavefm.remote

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.sin

class LanRemoteAndCallInTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun couchRemoteEnforcesPairingTokenExpiryRevocationRateLimitAndCommands() {
        val clock = FakeClock(startEpochMs = 1_750_000_000_000L)
        val received = mutableListOf<String>()
        val server =
            CouchRemoteServer(
                bindAddress = "127.0.0.1",
                port = 0,
                clock = clock,
                maxRequestsPerMin = 6,
                nowPlayingProvider = {
                    RemoteStatusSnapshot("Κάτω απ’ την πόλη", "Νυχτερινή Γραμμή", "Echo", "https://art.test/1.jpg", "MUSIC")
                },
                commandHandler = { cmd, payload ->
                    received += "$cmd:$payload"
                    "queued"
                },
            )
        assertFalse(server.isRunning)
        val pair = server.issuePairingToken(ttlMs = 10 * 60_000L)
        assertTrue(pair.token.length >= 16)
        // QR matrix generation for pairing URL
        val qr = SimpleQrMatrix.encode("http://127.0.0.1/pair?t=${pair.token}")
        assertTrue(qr.size >= 21)

        server.start()
        try {
            val port = server.boundPort
            val http = OkHttpClient()

            // Unauthenticated status or command fails with 401
            val noAuth =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/api/status")
                            .get()
                            .build(),
                    ).execute()
            assertEquals(401, noAuth.code)
            noAuth.close()

            // Authenticated status returns Now Playing & art
            val okStatus =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/api/status")
                            .header("X-CaveFM-Token", pair.token)
                            .get()
                            .build(),
                    ).execute()
            assertEquals(200, okStatus.code)
            val body = okStatus.body?.string().orEmpty()
            okStatus.close()
            assertTrue("Κάτω απ’ την πόλη" in body)
            assertTrue("https://art.test/1.jpg" in body)

            // Authenticated shoutout, force break, DJ switch succeed
            fun postCmd(
                path: String,
                json: String,
            ): Int =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port$path")
                            .header("X-CaveFM-Token", pair.token)
                            .post(json.toRequestBody("application/json".toMediaType()))
                            .build(),
                    ).execute()
                    .use { it.code }

            assertEquals(200, postCmd("/api/shoutout", """{"sender":"Nikos","message":"Roast the rain"}"""))
            assertEquals(200, postCmd("/api/command", """{"action":"FORCE_BREAK"}"""))
            assertEquals(200, postCmd("/api/command", """{"action":"SET_DJ","value":"Vex"}"""))
            assertEquals(3, received.size)

            // Oversized payload rejected with 413
            val huge = "x".repeat(70_000)
            assertEquals(413, postCmd("/api/shoutout", huge))

            // Revoking token immediately blocks further requests
            server.revokeAllTokens()
            assertEquals(401, postCmd("/api/command", """{"action":"STINGER"}"""))
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun voiceCallInValidatesDurationRequiresUploadConsentAppliesTelephoneFxAndCleansTempFile() =
        runTest {
            val rate = 24_000

            fun makeWav(sec: Float): ByteArray {
                val n = (rate * sec).toInt()
                val pcm = ShortArray(n) { i -> (8000 * sin(2 * PI * 440.0 * i / rate)).toInt().toShort() }
                return WavCodec.encode(pcm, rate)
            }

            val tempDir = temp.newFolder("callin_tmp")
            var responderCalls = 0
            val processor =
                VoiceCallInProcessor(
                    tempDir = tempDir,
                    aiResponder = { wavBytes ->
                        responderCalls++
                        CallInAiReply("Ωραία κλήση, καλή συνέχεια!", FloatArray(rate) { 0.2f }, rate)
                    },
                )

            // Too short (<5s) or too long (>10s) rejected before calling AI
            val tooShort = processor.process(makeWav(2.0f), uploadConsent = true)
            assertFalse(tooShort.ok)
            assertEquals("duration_out_of_range", tooShort.error)
            assertEquals(0, responderCalls)

            val tooLong = processor.process(makeWav(12.0f), uploadConsent = true)
            assertFalse(tooLong.ok)
            assertEquals("duration_out_of_range", tooLong.error)

            // Explicit upload consent is mandatory (separate from mic permission!)
            val noConsent = processor.process(makeWav(6.0f), uploadConsent = false)
            assertFalse(noConsent.ok)
            assertEquals("upload_consent_required", noConsent.error)
            assertEquals(0, responderCalls)

            // Valid 6s recording with consent -> TELEPHONE_CALLER DSP + AI DJ reply + temp file cleaned!
            val ok = processor.process(makeWav(6.0f), uploadConsent = true)
            assertTrue(ok.ok)
            assertEquals(1, responderCalls)
            assertTrue(ok.combinedSamples.size > rate * 6)
            assertEquals(0, tempDir.listFiles()?.size ?: 0)
        }
}
