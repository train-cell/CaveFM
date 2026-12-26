package com.cavefm.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.di.StorageGraph
import com.cavefm.radio.MusicSourceType
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** FIX-17 (Local SAF revocation), NEW-07 (Play-next & 1k tracks), NEW-08 (Smart Shuffle), NEW-17 (ICY fallback). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class Sources42Test {
    @Test
    fun fix17_and_new07_localFolderPlayNextQueue1000TracksAndRevocation() =
        runTest {
            var granted = true
            val tracks = (0 until 1000).map { LocalAudioTrack("uri_$it", "Track $it", "Artist ${it % 25}", 180_000L, "audio/mpeg") }
            val src = LocalFolderMusicSource(FakeKeyValueStore(), FakeClock(), { granted }, { tracks })
            src.selectFolder("content://tree/music")
            assertEquals(1000, src.catalogState.value.size)

            src.queueNext("uri_5")
            src.queueNext("uri_9", front = true)
            assertEquals(listOf("uri_9", "uri_5"), src.playNextState.value)
            src.removeFromQueue("uri_9")
            assertEquals("uri_5", src.nextInQueue()?.id)
            assertEquals("uri_5", src.advanceNext()?.uri)
            assertTrue(src.playNextState.value.isEmpty())

            granted = false
            src.refreshCatalog()
            assertTrue(src.permissionRevoked)
            assertTrue(src.catalogState.value.isEmpty())
        }

    @Test
    fun new08_smartShuffle100StepsInvariantsAndEdgeCases() {
        val tracks = (0 until 12).map { LocalAudioTrack("u$it", "T$it", "Artist${it % 4}", 200_000L, "audio/mpeg") }
        val rng = Random(42)
        val recentTracks = ArrayDeque<String>()
        val recentArtists = ArrayDeque<String>()
        var cur = 0
        val counts = IntArray(tracks.size)
        repeat(100) {
            recentTracks.addLast(tracks[cur].uri)
            if (recentTracks.size > 10) recentTracks.removeFirst()
            SmartShuffle.normalizedArtist(tracks[cur].artist)?.let { a ->
                recentArtists.addLast(a)
                if (recentArtists.size > 2) recentArtists.removeFirst()
            }
            val next = SmartShuffle.pickNext(tracks, cur, recentTracks.toList(), recentArtists.toList(), rng)
            assertNotEquals("No immediate repeat", cur, next)
            cur = next
            counts[cur]++
        }
        assertTrue("No starvation across 100 steps", counts.all { it > 0 })
        assertEquals(0, SmartShuffle.pickNext(emptyList(), 0, emptyList(), emptyList(), rng))
        assertEquals(0, SmartShuffle.pickNext(tracks.take(1), 0, emptyList(), emptyList(), rng))
        assertEquals(1, SmartShuffle.pickNext(tracks.take(2), 0, listOf("u0"), listOf("artist0"), rng))
        val solo = (0 until 4).map { LocalAudioTrack("s$it", "S$it", "SoloBand", 180_000L, "audio/mpeg") }
        assertNotEquals(0, SmartShuffle.pickNext(solo, 0, listOf("s0"), listOf("soloband"), rng))
    }

    @Test
    fun new17_icyFallback10sNoSwitch15sSwitchOnceAnd14sStopCancels() =
        runTest {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val storage = StorageGraph(ctx, FakeClock(), SecureStorage(AesGcmSecretCipher(ByteArray(32) { 3 }), FakeKeyValueStore()))
            try {
                storage.settingsRepo.update { it.copy(icyFallbackEnabled = true) }
                var gen = 1L
                var curSource = MusicSourceType.ICY_STREAM
                val selected = mutableListOf<MusicSourceType>()
                val ctrl =
                    IcyFallbackController(
                        scope = this,
                        storage = storage,
                        isCurrent = { it == gen },
                        currentSource = { curSource },
                        isOutputValid = { true },
                        isUserPaused = { false },
                        setProblem = {},
                        select = {
                            curSource = it
                            selected += it
                        },
                        folderReady = { true },
                        onFallback = {},
                    )
                // 10s transient cancelled before 15s -> NO switch!
                ctrl.schedule(1L)
                advanceTimeBy(10_000L)
                ctrl.cancelPending()
                advanceTimeBy(10_000L)
                assertTrue(selected.isEmpty())

                // Stop at 14s (generation changes) -> NO switch!
                ctrl.schedule(1L)
                advanceTimeBy(14_000L)
                gen = 2L
                advanceTimeBy(5_000L)
                assertTrue(selected.isEmpty())

                // Persistent 15s error -> switches ONCE to LOCAL_FOLDER!
                ctrl.schedule(2L)
                advanceTimeBy(16_000L)
                runCurrent()
                assertEquals(listOf(MusicSourceType.LOCAL_FOLDER), selected)
                assertTrue(ctrl.active())

                ctrl.returnToStream()
                assertEquals(MusicSourceType.ICY_STREAM, curSource)
                assertFalse(ctrl.active())
            } finally {
                storage.db.close()
            }
        }
}
