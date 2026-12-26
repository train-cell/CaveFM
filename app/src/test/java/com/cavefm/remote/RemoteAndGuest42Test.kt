package com.cavefm.remote

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.SegmentType
import com.cavefm.radio.ShoutoutDisplayStatus
import com.cavefm.radio.ShoutoutStatusResolver
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

/** FIX-21 (Couch Remote HTTP errors/idempotency), FIX-22 (shared status), NEW-15 (Guest isolation & atomic approve). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteAndGuest42Test {
    @Test
    fun fix21_couchRemoteHttpErrorsIdempotencyAndStatus() {
        val idsByReq = mutableMapOf<String, Long>()
        var seq = 10L
        val server =
            CouchRemoteServer(
                bindAddress = "127.0.0.1",
                port = 0,
                clock = FakeClock(),
                nowPlayingProvider = { RemoteStatusSnapshot("Song", "Artist", "Echo", null, "LIVE") },
                commandHandler = { action, payload, reqId ->
                    if (action == "command" && payload == "force_break") {
                        RemoteCommandResult(false, "rejected", "demo", requestId = reqId)
                    } else if (action == "shoutout") {
                        val id = reqId?.let { idsByReq.getOrPut(it) { ++seq } } ?: ++seq
                        RemoteCommandResult(true, "queued", shoutoutId = id, requestId = reqId)
                    } else {
                        RemoteCommandResult(false, "rejected", "unknown")
                    }
                },
                shoutoutStatusProvider = { id -> if (id == 11L) "queued" else "unknown" },
            )
        server.start("127.0.0.1")
        try {
            val tok = server.issuePairingToken().token
            val base = "http://127.0.0.1:${server.boundPort}"

            val c1 =
                (URL("$base/api/command").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("X-CaveFM-Token", tok)
                    outputStream.use { it.write("force_break".toByteArray()) }
                }
            assertEquals(409, c1.responseCode)
            val errBody = c1.errorStream.bufferedReader().readText()
            assertTrue(errBody.contains("\"ok\":false") && errBody.contains("\"demo\""))

            fun postShout(reqId: String): String {
                val conn =
                    (URL("$base/api/shoutout").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("X-CaveFM-Token", tok)
                        setRequestProperty("X-CaveFM-Request-Id", reqId)
                        outputStream.use { it.write("Hello Cave!".toByteArray()) }
                    }
                assertEquals(200, conn.responseCode)
                return conn.inputStream.bufferedReader().readText()
            }
            assertEquals(postShout("req-1"), postShout("req-1"))
            assertEquals(1, idsByReq.size)

            val st =
                (URL("$base/api/shoutout-status?id=11").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("X-CaveFM-Token", tok)
                }
            assertEquals(200, st.responseCode)
            assertTrue(
                st.inputStream
                    .bufferedReader()
                    .readText()
                    .contains("\"queued\""),
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun fix22_sharedShoutoutStatusPrecedenceAndActiveCounter() {
        val now = 10_000L
        val item = ShoutoutEntity(id = 42, createdAtEpochMs = 1000L, sender = "N", message = "Hi", requestedTrackUri = "spotify:track:1")
        val armed =
            ArmedBreak(
                armedForTrackId = "t1",
                segmentType = SegmentType.LISTENER_SHOUTOUT,
                filePath = "",
                transcript = "",
                personaName = "Echo",
                llmModel = "",
                ttsModel = "",
                ttsKeyId = "",
                llmKeyId = "",
                llmMs = 0,
                ttsMs = 0,
                dspMs = 0,
                durationSec = 5f,
                shoutoutId = 42,
            )
        assertEquals(ShoutoutDisplayStatus.ARMED_READY, ShoutoutStatusResolver.resolve(item, armed, null, false, false, now))
        assertFalse(ShoutoutStatusResolver.canRetry(ShoutoutDisplayStatus.ARMED_READY))

        val expired = item.copy(windowEndMs = 5_000L)
        assertEquals(ShoutoutDisplayStatus.EXPIRED, ShoutoutStatusResolver.resolve(expired, null, null, false, false, now))
        assertFalse(ShoutoutStatusResolver.isActiveCountable(expired, now))
        assertTrue(ShoutoutStatusResolver.canRetry(ShoutoutDisplayStatus.EXPIRED))
    }

    @Test
    fun new15_guestTokenIsolationRevokeAndAtomicDoubleApprove() =
        runTest {
            val db =
                Room
                    .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), CaveFmDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val server =
                CouchRemoteServer(
                    bindAddress = "127.0.0.1",
                    port = 0,
                    clock = FakeClock(),
                    nowPlayingProvider = { RemoteStatusSnapshot("S", "A", "Echo", null, "LIVE", guestEnabled = true) },
                    commandHandler = { _, _, _ -> RemoteCommandResult(true, "ok") },
                    guestSubmitHandler = { _, _, _, _, reqId -> RemoteCommandResult(true, "pending_review", requestId = reqId) },
                )
            server.start("127.0.0.1")
            try {
                val guestTok = server.issueGuestToken().token
                val opTok = server.issuePairingToken().token
                val base = "http://127.0.0.1:${server.boundPort}"

                val forbidden =
                    (URL("$base/api/command").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("X-CaveFM-Token", guestTok)
                        outputStream.use { it.write("force_break".toByteArray()) }
                    }
                assertEquals(403, forbidden.responseCode)

                val okGuest =
                    (URL("$base/api/guest").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("X-CaveFM-Token", guestTok)
                        outputStream.use { it.write("Hello host!".toByteArray()) }
                    }
                assertEquals(200, okGuest.responseCode)

                server.revokeGuestTokens()
                val afterRevoke =
                    (URL("$base/api/guest").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("X-CaveFM-Token", guestTok)
                        outputStream.use { it.write("After".toByteArray()) }
                    }
                assertEquals(401, afterRevoke.responseCode)
                val opOk =
                    (URL("$base/api/status").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("X-CaveFM-Token", opTok)
                    }
                assertEquals(200, opOk.responseCode)

                val gid =
                    db.guestDedicationDao().insert(
                        GuestDedicationEntity(
                            guestToken = guestTok,
                            requestId = "r1",
                            sender = "Alex",
                            message = "Hi",
                            createdAtEpochMs = 1000L,
                            expiresEpochMs = null,
                        ),
                    )
                assertEquals(1, db.guestDedicationDao().claimPending(gid, "Edited", allowAi = false))
                assertEquals(0, db.guestDedicationDao().claimPending(gid, "Edited", allowAi = false))
            } finally {
                server.stop()
                db.close()
            }
        }
}
