package com.cavefm.radio

import com.cavefm.brain.TtsAudio
import com.cavefm.brain.TtsGateway
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssetFactoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeTts : TtsGateway {
        var calls = 0
        var fail = false

        override suspend fun synthesize(
            apiKey: String,
            model: String,
            directorNote: String,
            script: String,
            voiceName: String,
            callerVoice: String?,
        ): TtsAudio {
            calls++
            check(!fail)
            // 0.2 s of tone at 24 kHz.
            val n = 4800
            return TtsAudio(FloatArray(n) { (kotlin.math.sin(it * 0.05) * 0.4).toFloat() }, 24000)
        }
    }

    private fun factory(tts: TtsGateway) =
        AssetFactory(
            assetsRoot = folder.newFolder("assets"),
            tts = tts,
            apiKey = { "key" },
            ttsModel = { "tts-model" },
            clock = FakeClock(),
        )

    @Test
    fun buildMissingRendersAll38AssetsAndIsIdempotent() =
        runTest {
            val tts = FakeTts()
            val f = factory(tts)
            val progress = mutableListOf<String>()
            val counts = f.buildMissing({ label, _, _ -> progress.add(label) })
            assertEquals(3, counts.sfx)
            assertEquals(15, counts.stingers)
            assertEquals(10, counts.skits)
            assertEquals(10, counts.fallbacks)
            assertEquals(38, counts.total)
            assertTrue(progress.any { it.contains("Stinger") })
            val ttsCallsAfterFirst = tts.calls
            // Second run: everything already exists -> zero TTS calls.
            val counts2 = f.buildMissing({ _, _, _ -> })
            assertEquals(38, counts2.total)
            assertEquals(ttsCallsAfterFirst, tts.calls)
        }

    @Test
    fun regenerateReplacesSingleFile() =
        runTest {
            val tts = FakeTts()
            val f = factory(tts)
            f.buildMissing({ _, _, _ -> })
            val before = tts.calls
            val stinger = com.cavefm.domain.defaults.DefaultStationBible.stingers[0]
            val file = f.regenerate(stinger)
            assertTrue(file?.exists() == true)
            assertEquals(before + 1, tts.calls)
        }

    @Test
    fun cancellationStopsEarly() =
        runTest {
            val tts = FakeTts()
            val f = factory(tts)
            var seen = 0
            f.buildMissing({ _, done, _ ->
                seen = done
            }, isCancelled = { seen >= 2 })
            assertTrue("cancelled too late: $seen", seen < 38)
        }

    @Test
    fun failedRegenKeepsGoodWav() =
        runTest {
            val tts = FakeTts()
            val f = factory(tts)
            val script =
                com.cavefm.domain.defaults.DefaultStationBible.stingers
                    .first()
            val file = requireNotNull(f.regenerate(script))
            val before = file.readBytes()
            tts.fail = true
            org.junit.Assert.assertNull(f.regenerate(script))
            org.junit.Assert.assertArrayEquals(before, file.readBytes())
        }
}
