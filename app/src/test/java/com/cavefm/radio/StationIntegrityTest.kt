package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StationIntegrityTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun invalidStationCannotReplaceLastGoodSettings() {
        val settings = SettingsRepository(FakeKeyValueStore())
        val original = settings.settings.value
        for (bad in listOf(
            """{"formatClock":{"multiSpeakerEveryNBreaks":0}}""",
            """{"formatClock":{"djBreakMinTracks":8,"djBreakMaxTracks":2}}""",
            """{"timezone":"not/a/zone"}""",
            """{"ttsModels":[]}""",
            """{"lat":-190}""",
            """{"audio":{"cacheMaxFiles":0}}""",
        )) {
            assertFalse(bad, settings.importJson(bad))
            assertTrue(original == settings.settings.value)
        }
    }

    @Test
    fun noSamplesIsUnknown() {
        assertTrue(TelemetrySnapshot().preGenSlaPercent.isNaN())
    }

    @Test
    fun corruptFallbackCannotBeArmed() =
        runTest {
            folder.newFile("bad.wav").writeText("broken")
            assertNull(AssetFallbackSource(folder.root).random())
        }

    @Test
    fun rejectNonPcm() {
        val data = WavCodec.encode(shortArrayOf(123), 24000)
        data[20] = 3
        assertTrue(runCatching { WavCodec.decode(data) }.isFailure)
    }
}
