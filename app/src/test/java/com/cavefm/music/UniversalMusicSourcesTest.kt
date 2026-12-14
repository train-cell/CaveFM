package com.cavefm.music

import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalMusicSourcesTest {
    @Test
    fun switchableSourceDropsLatePollResultFromPreviousSourceAndEnforcesMetadataPrivacy() =
        runTest {
            val lateGate = CompletableDeferred<TrackInfo?>()
            val oldSource =
                object : MusicSource {
                    override val type = MusicSourceType.LOCAL_FOLDER
                    override val capabilities =
                        SourceCapabilities(canBrowsePlaylists = false, canControlPlayback = true, allowsAiMetadata = false)

                    override suspend fun state(): TrackInfo? = lateGate.await()

                    override suspend fun nextInQueue(): TrackInfo? = null

                    override suspend fun playContext(uri: String?): Boolean = false
                }
            val newSource =
                object : MusicSource {
                    override val type = MusicSourceType.DEMO
                    override val capabilities =
                        SourceCapabilities(canBrowsePlaylists = false, canControlPlayback = true, allowsAiMetadata = true)

                    override suspend fun state(): TrackInfo =
                        TrackInfo("demo_1", "Neon Subway", "Cave Synth", durationMs = 60_000, progressMs = 10_000, isPlaying = true)

                    override suspend fun nextInQueue(): TrackInfo =
                        TrackInfo("demo_2", "Rain Signal", "Cave Synth", durationMs = 60_000, progressMs = 0, isPlaying = false)

                    override suspend fun playContext(uri: String?): Boolean = true
                }
            val switcher = SwitchableMusicSource(oldSource)
            var invalidations = 0
            switcher.onSourceChanged = { invalidations++ }

            val inFlight = async { switcher.state() }
            runCurrent()
            switcher.switchTo(newSource)
            lateGate.complete(
                TrackInfo(
                    "secret_1",
                    "CANARY_PRIVATE_TITLE",
                    "CANARY_PRIVATE_ARTIST",
                    durationMs = 180_000,
                    progressMs = 20_000,
                    isPlaying = true,
                ),
            )
            runCurrent()

            // Late result from oldSource is ignored!
            assertNull(inFlight.await())
            assertEquals(1, invalidations)
            assertEquals("demo_1", switcher.state()?.id)

            // Metadata privacy gate strips titles when allowsAiMetadata == false
            switcher.switchTo(oldSource)
            val privateTrack =
                TrackInfo("priv_1", "CANARY_SECRET_SONG", "CANARY_SECRET_BAND", durationMs = 180_000, progressMs = 10_000, isPlaying = true)
            val sanitized = MetadataPrivacyGate.forAi(privateTrack, switcher.capabilities)
            assertNull(sanitized)
            assertFalse(MetadataPrivacyGate.describeForPrompt(privateTrack, switcher.capabilities).contains("CANARY"))
        }

    @Test
    fun demoSourceProvidesZeroNetwork60SecondBroadcastWithThreeVoices() =
        runTest {
            val clock = FakeClock()
            val demo = DemoMusicSource(clock)
            assertEquals(MusicSourceType.DEMO, demo.type)
            assertFalse(demo.capabilities.canBrowsePlaylists)
            assertTrue(demo.capabilities.allowsAiMetadata)

            demo.start()
            val first = demo.state()
            assertNotNull(first)
            assertTrue(first!!.isPlaying)
            val second = demo.nextInQueue()
            assertNotNull(second)
            assertTrue(first.id != second!!.id)

            // Synthesizes 3 distinct original demo clips & royalty-free synth loop offline
            val clips = demo.generateDemoVoiceClips()
            assertEquals(3, clips.size)
            assertEquals(3, clips.map { it.personaName }.distinct().size)
            assertTrue(clips.all { it.samples.size >= 24_000 })

            // Controlled transition happens within 60s and demo auto-completes at 60s
            clock.advanceBy(26_000L)
            val transitioned = demo.state()
            assertEquals(second.id, transitioned?.id)

            clock.advanceBy(36_000L)
            assertTrue(demo.isCompleted)
            assertFalse(demo.state()!!.isPlaying)
        }

    @Test
    fun localFolderSourcePersistsStateAndHandlesPermissionRevoke() =
        runTest {
            val store = FakeKeyValueStore()
            var hasPermission = true
            val catalog =
                listOf(
                    LocalAudioTrack("content://tree/1", "Midnight Tape", "Analog Unit", 180_000L, "audio/flac"),
                    LocalAudioTrack("content://tree/2", "Concrete Echo", "Subway Mono", 210_000L, "audio/mpeg"),
                    LocalAudioTrack("content://tree/3", "Last Tram", "Athens Dub", 195_000L, "audio/ogg"),
                )
            val source =
                LocalFolderMusicSource(
                    store = store,
                    clock = FakeClock(),
                    permissionCheck = { hasPermission },
                    folderScanner = { catalog },
                )
            source.selectFolder("content://com.android.externalstorage/tree/music")
            assertEquals("Midnight Tape", source.state()?.name)
            assertEquals("Concrete Echo", source.nextInQueue()?.name)

            source.advanceNext()
            assertEquals("Concrete Echo", source.state()?.name)

            // Process restart restores persisted folder URI and track index
            val restored =
                LocalFolderMusicSource(
                    store = store,
                    clock = FakeClock(),
                    permissionCheck = { hasPermission },
                    folderScanner = { catalog },
                )
            assertEquals("Concrete Echo", restored.state()?.name)

            // Revoked SAF permission clears state cleanly without crashing
            hasPermission = false
            assertNull(restored.state())
            assertTrue(restored.permissionRevoked)
        }

    @Test
    fun mediaSessionSensorDeduplicatesEventsAndFallsBackWhenRevoked() =
        runTest {
            var listenerEnabled = true
            val sensor = MediaSessionTrackSensor(isListenerPermitted = { listenerEnabled })
            assertTrue(sensor.isActive)

            val trackA = TrackInfo("ms_1", "Wire", "Static Band", durationMs = 200_000, progressMs = 10_000, isPlaying = true)
            val trackB = TrackInfo("ms_2", "Pulse", "Static Band", durationMs = 180_000, progressMs = 500, isPlaying = true)
            assertTrue(sensor.onMediaControllerMetadata(trackA))
            assertTrue(sensor.onMediaControllerMetadata(trackB))
            // Simultaneous REST poll with same track ID does NOT fire a duplicate transition
            assertFalse(sensor.onRestPoll(trackB))
            assertEquals(2, sensor.transitionCount)

            // Revoking permission degrades to polling fallback cleanly
            listenerEnabled = false
            assertFalse(sensor.isActive)
            assertNull(sensor.activePackage)
        }

    @Test
    fun icyStreamParserExtractsMidBlockStreamTitleAndHandlesDisconnect() {
        val metaInt = 16
        val audioChunk = ByteArray(metaInt) { 0x11 }
        val metaPayload = "StreamTitle='Night Bus - Underground Dub';".toByteArray(Charsets.UTF_8)
        val paddedLen = ((metaPayload.size + 15) / 16) * 16
        val metaBlock = ByteArray(1 + paddedLen)
        metaBlock[0] = (paddedLen / 16).toByte()
        metaPayload.copyInto(metaBlock, destinationOffset = 1)
        val streamBytes = audioChunk + metaBlock + audioChunk

        val titles = mutableListOf<String>()
        IcyStreamParser.parseStream(ByteArrayInputStream(streamBytes), metaInt) { title -> titles += title }
        assertEquals(listOf("Night Bus - Underground Dub"), titles)

        val parsed = IcyStreamParser.toTrackInfo("Night Bus - Underground Dub", "https://stream.example/cave")
        assertEquals("Night Bus", parsed.artist)
        assertEquals("Underground Dub", parsed.name)
    }
}
