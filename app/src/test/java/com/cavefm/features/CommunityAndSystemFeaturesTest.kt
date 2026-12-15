package com.cavefm.features

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.CachePruner
import com.cavefm.radio.LivePlaybackPriorityGate
import com.cavefm.testutil.FakeAudioPlayer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class CommunityAndSystemFeaturesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun hallOfFameSavesClipOutsidePrunableCacheAndRendersGreekQuoteCard() {
        val cacheDir = temp.newFolder("breaks")
        val savedDir = temp.newFolder("saved_clips")
        val sourceWav = File(cacheDir, "break_100.wav")
        sourceWav.writeBytes(WavCodec.encode(ShortArray(2400) { 2000 }, 24_000))

        val manager = HallOfFameManager(savedDir)
        val saved = manager.bookmarkClip(breakId = "brk_1", sourceFile = sourceWav)
        assertNotNull(saved)
        assertTrue(saved!!.exists())

        // CachePruner wipes temporary cache, but Hall of Fame saved clip survives!
        CachePruner.prune(cacheDir, maxFiles = 10, maxAgeHours = 12, nowEpochMs = System.currentTimeMillis(), clear = true)
        assertFalse(sourceWav.exists())
        assertTrue(saved.exists())

        // Quote card PNG metadata / SVG-or-PNG render handles multi-line Greek safely
        val cardFile = manager.exportQuoteCardSvg(breakId = "brk_1", djName = "Echo", quote = "Για όποιον πρόλαβε το τελευταίο λεωφορείο.")
        assertTrue(cardFile.exists())
        val content = cardFile.readText()
        assertTrue("Echo" in content)
        assertTrue("λεωφορείο" in content)
    }

    @Test
    fun stationPacksRoundTripAllFourPacksWithZeroSecretsDiffAndUndo() {
        val packsDir = File("../station-packs").takeIf { it.exists() } ?: File("station-packs")
        val packs = StationPackManager.loadBuiltInPacks(packsDir)
        assertEquals(4, packs.size)
        val ids = packs.map { it.id }.toSet()
        assertTrue("athens-1088-underground" in ids)
        assertTrue("london-pirate-fm" in ids)
        assertTrue("nyc-midnight-static" in ids)
        assertTrue("berlin-sub-basement" in ids)

        packs.forEach { pack ->
            assertEquals("MIT", pack.license)
            assertTrue(pack.schemaVersion >= 1)
            assertTrue(pack.personas.size >= 2)
            val serialized = StationPackManager.encode(pack)
            assertFalse("AIza" in serialized)
            assertFalse("Bearer" in serialized)
            val roundTripped = StationPackManager.decode(serialized)
            assertEquals(pack.id, roundTripped?.id)
        }

        val currentSettings = StationSettings(stationName = "My Radio", city = "Patras")
        val currentPersonas = listOf(DjPersona(name = "CustomDJ", startHour = 0, endHour = 24))
        val target = packs.first { it.id == "london-pirate-fm" }
        val diff = StationPackManager.previewDiff(currentSettings, currentPersonas, target)
        assertTrue(diff.personaChanges.isNotEmpty())

        val applied = StationPackManager.applyWithUndo(currentSettings, currentPersonas, target)
        assertEquals(target.stationName, applied.settings.stationName)
        assertEquals(currentSettings.city, applied.settings.city) // preserves user's private location!
        assertEquals(currentSettings, applied.undoSnapshot.settings)
        assertEquals(currentPersonas, applied.undoSnapshot.personas)
    }

    @Test
    fun customAudioImporterValidatesMimeDurationDiskAndMastersAtomically() =
        runTest {
            val soundboardDir = temp.newFolder("soundboard")
            val importer = CustomAudioImporter(soundboardDir, minFreeDiskMb = 50L)

            // Invalid MIME rejected
            val badMime = importer.importWav("airhorn", "text/plain", byteArrayOf(1, 2, 3), freeDiskMb = 500L)
            assertFalse(badMime.ok)
            assertEquals("unsupported_mime", badMime.error)

            // Truncated WAV rejected
            val truncated = importer.importWav("airhorn", "audio/wav", byteArrayOf(1, 2, 3, 4), freeDiskMb = 500L)
            assertFalse(truncated.ok)
            assertEquals("invalid_audio", truncated.error)

            // Low disk rejected
            val rate = 24_000
            val validWav = WavCodec.encode(ShortArray(rate * 2) { i -> (5000 * sin(2 * PI * 440.0 * i / rate)).toInt().toShort() }, rate)
            val lowDisk = importer.importWav("airhorn", "audio/wav", validWav, freeDiskMb = 10L)
            assertFalse(lowDisk.ok)
            assertEquals("low_disk", lowDisk.error)

            // Too long (>30s) rejected
            val tooLongWav = WavCodec.encode(ShortArray(rate * 35), rate)
            val longRes = importer.importWav("long_clip", "audio/wav", tooLongWav, freeDiskMb = 500L)
            assertFalse(longRes.ok)
            assertEquals("duration_exceeded", longRes.error)

            // Valid WAV succeeds & plays through LivePlaybackPriorityGate
            val ok = importer.importWav("airhorn", "audio/wav", validWav, freeDiskMb = 500L)
            assertTrue(ok.ok)
            assertTrue(ok.file!!.exists())
            val gate = LivePlaybackPriorityGate(FakeAudioPlayer())
            val playRes = importer.playClip(ok.file!!, gate)
            assertTrue(playRes.success)
        }

    @Test
    fun automationPolicyIsOffByDefaultValidatesTokenAndRejectsUnknownActions() {
        val policy =
            AutomationCommandPolicy(
                enabledProvider = { true },
                tokenProvider = { "local-tasker-secret-42" },
            )
        // Disabled rejects everything
        val disabled = AutomationCommandPolicy(enabledProvider = { false }, tokenProvider = { "local-tasker-secret-42" })
        assertFalse(disabled.validate("com.cavefm.ACTION_START", "local-tasker-secret-42", null).allowed)

        // Wrong token rejected
        assertFalse(policy.validate("com.cavefm.ACTION_START", "wrong", null).allowed)
        // Unknown action rejected
        assertFalse(policy.validate("com.cavefm.ACTION_WIPE_ALL", "local-tasker-secret-42", null).allowed)
        // Valid actions accepted
        assertTrue(policy.validate("com.cavefm.ACTION_SHOUTOUT", "local-tasker-secret-42", "Home sweet home").allowed)
        assertTrue(policy.validate("com.cavefm.ACTION_SET_MOOD", "local-tasker-secret-42", "SAVAGE_ROAST").allowed)
        assertTrue(policy.validate("com.cavefm.ACTION_TRIGGER_BREAK", "local-tasker-secret-42", null).allowed)
        assertTrue(policy.validate("com.cavefm.ACTION_STOP", "local-tasker-secret-42", null).allowed)
    }

    @Test
    fun talkoverCalibrationCancelRestoresGainAndSavePersists() {
        var savedGain = -1.5f
        val session = TalkoverCalibrationSession(initialGainDb = savedGain)
        session.adjustGain(+3.0f)
        assertEquals(3.0f, session.previewGainDb, 0.01f)
        // Cancel restores initial gain
        assertEquals(-1.5f, session.cancel(), 0.01f)

        session.adjustGain(+2.5f)
        savedGain = session.commit()
        assertEquals(2.5f, savedGain, 0.01f)
    }
}
