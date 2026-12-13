package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.domain.model.SegmentType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AssetFallbackSourceTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun randomReturnsMasteredOfflineArtifact() =
        runTest {
            val dir = folder.newFolder("fallback")
            val wav = File(dir, "fallback_200.wav")
            wav.writeBytes(WavCodec.encode(shortArrayOf(0, 500, -500), 24000))
            val source = AssetFallbackSource(dir)
            val artifact = source.random()
            assertTrue("fallback must exist", artifact != null)
            assertEquals(SegmentType.OFFLINE_FALLBACK, artifact!!.segmentType)
            assertEquals(wav.path, artifact.filePath)
            assertEquals("offline", artifact.llmModel)
            assertTrue(artifact.durationSec > 0f)
        }

    @Test
    fun emptyDirectoryYieldsNull() =
        runTest {
            val dir = folder.newFolder("empty")
            assertNull(AssetFallbackSource(dir).random())
        }
}
