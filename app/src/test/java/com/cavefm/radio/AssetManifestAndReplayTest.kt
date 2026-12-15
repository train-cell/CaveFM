package com.cavefm.radio

import com.cavefm.brain.TtsAudio
import com.cavefm.brain.TtsGateway
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AssetManifestAndReplayTest {
    @get:Rule val temp = TemporaryFolder()

    private class CountingTts : TtsGateway {
        var calls = 0

        override suspend fun synthesize(
            apiKey: String,
            model: String,
            directorNote: String,
            script: String,
            voiceName: String,
            callerVoice: String?,
        ): TtsAudio {
            calls++
            return TtsAudio(FloatArray(24_000) { 0.25f }, 24_000)
        }
    }

    @Test
    fun assetManifestDetectsCorruptAndOutdatedClipsAndSelectivelyRebuilds() =
        runTest {
            val root = temp.newFolder("assets")
            val tts = CountingTts()
            val factory =
                AssetFactory(
                    assetsRoot = root,
                    tts = tts,
                    apiKey = { "test-key" },
                    ttsModel = { "gemini-3.8-flash-tts" },
                    clock = FakeClock(),
                    rpmSpacerMs = 0L,
                )
            val script = DefaultStationBible.offlineFallbacks.first()
            val file = factory.regenerate(script)
            assertNotNull(file)
            assertEquals(1, tts.calls)

            val healthy = factory.inspectAsset(script)
            assertEquals(AssetHealth.VALID, healthy.health)
            assertTrue(healthy.durationSec > 0.5f)
            assertEquals(64, healthy.sha256.length)

            // Truncating/corrupting WAV is detected before live use
            file!!.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertEquals(AssetHealth.CORRUPT, factory.inspectAsset(script).health)

            // Selective rebuild fixes the corrupt clip without touching already-valid assets
            val rebuilt = factory.rebuildUnhealthy(listOf(script))
            assertEquals(1, rebuilt)
            assertEquals(AssetHealth.VALID, factory.inspectAsset(script).health)
            assertEquals(2, tts.calls)

            // Modified text marks existing file OUTDATED
            val modified = script.copy(text = script.text + " updated")
            assertEquals(AssetHealth.OUTDATED, factory.inspectAsset(modified).health)
        }

    @Test
    fun incidentReplayFixtureReproducesStaleAndRepeatAndSeek() =
        runTest {
            val fixtureJson =
                """
                {
                  "name": "stale_mute_and_repeat_05",
                  "events": [
                    {"tMs": 0, "cmd": "TRACK", "trackId": "A", "progressMs": 170000, "durationMs": 200000},
                    {"tMs": 1000, "cmd": "MUTE"},
                    {"tMs": 2000, "cmd": "TRACK", "trackId": "B", "progressMs": 1000, "durationMs": 200000},
                    {"tMs": 3000, "cmd": "UNMUTE"},
                    {"tMs": 4000, "cmd": "TRACK", "trackId": "C", "progressMs": 1000, "durationMs": 200000}
                  ]
                }
                """.trimIndent()
            val outcome = IncidentReplayer.replay(fixtureJson, this)
            assertEquals(0, outcome.plays)
            assertNull(outcome.finalArmedTrackId)
            assertEquals(DirectorPhase.MONITORING, outcome.finalPhase)

            // Repeat same track ID from >85% back to <10s triggers armed break once; seek backward from 70% to 30% does NOT fire
            val repeatAndSeekJson =
                """
                {
                  "name": "repeat_and_seek",
                  "events": [
                    {"tMs": 0, "cmd": "TRACK", "trackId": "R1", "progressMs": 140000, "durationMs": 200000},
                    {"tMs": 1000, "cmd": "TRACK", "trackId": "R1", "progressMs": 60000, "durationMs": 200000},
                    {"tMs": 2000, "cmd": "TRACK", "trackId": "R1", "progressMs": 180000, "durationMs": 200000},
                    {"tMs": 3000, "cmd": "TRACK", "trackId": "R1", "progressMs": 2000, "durationMs": 200000}
                  ]
                }
                """.trimIndent()
            val repeatOutcome = IncidentReplayer.replay(repeatAndSeekJson, this)
            assertEquals(1, repeatOutcome.plays)
        }

    @Test
    fun previewAudioIsDeferredOrRejectedWhenLiveBreakIsOnAir() =
        runTest {
            val audio = FakeAudioPlayer()
            val gate = LivePlaybackPriorityGate(audio)
            assertFalse(gate.isLiveActive)
            val previewAllowed = gate.playPreview(FloatArray(480), 24_000)
            assertTrue(previewAllowed.success)

            gate.setLiveActive(true)
            val blocked = gate.playPreview(FloatArray(480), 24_000)
            assertFalse(blocked.success)
            assertEquals("live_priority", blocked.rejectedReason)
        }
}
