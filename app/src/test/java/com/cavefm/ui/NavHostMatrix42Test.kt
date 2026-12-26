package com.cavefm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.SourceProblem
import com.cavefm.music.SourceProblemKind
import com.cavefm.radio.DirectorState
import com.cavefm.radio.RadioDirector
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.navigation.CaveFmNavHost
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowStatFs
import java.io.File

/**
 * Extended visual, accessibility & locale matrix verification covering:
 * FIX-05 (Vault @ 2x), FIX-17 (Source problem direct reselect), FIX-18 (EN wizard/vault/compact),
 * NEW-03 (Tablet 600x960 Living Room distance Kiosk skin 04).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "el-rGR-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavHostMatrix42Test {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var c: AppContainer
    private lateinit var vm: StationViewModel

    @After
    fun tearDown() {
        if (::c.isInitialized) {
            ui.activityRule.scenario.close()
            c.appScope.cancel()
            runBlocking { withTimeoutOrNull(1200) { c.appScope.coroutineContext[Job]?.join() } }
            c.close()
        }
    }

    private fun mount(
        scale: Float = 1f,
        onboardingDone: Boolean = false,
    ) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ShadowStatFs.registerStats(app.filesDir, 9_000_000, 4_000_000, 3_000_000)
        c = AppContainer(app, SecureStorage(AesGcmSecretCipher(ByteArray(32) { 9 }), FakeKeyValueStore()))
        if (onboardingDone) c.settingsRepo.update { it.copy(onboardingCompleted = true) }
        vm = StationViewModel(c.director, c.settingsRepo, c.shoutoutSource, c.clock, scope = c.appScope)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                CaveFmTheme { CaveFmNavHost(c, vm) }
            }
        }
        ui.waitForIdle()
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        val view = ui.activity.findViewById<View>(android.R.id.content)
        if (view.width <= 0 || view.height <= 0) return
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnIdle { view.draw(Canvas(bmp)) }
        val outDir = File("../docs/evidence/after").apply { mkdirs() }
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun directorFlow(): MutableStateFlow<DirectorState> {
        val f = RadioDirector::class.java.getDeclaredField("stateFlow").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return f.get(c.director) as MutableStateFlow<DirectorState>
    }

    @Test
    fun fix17_sourceProblemShowsRefolderDirectlyOnAir() {
        mount(onboardingDone = true)
        c.settingsRepo.update { it.copy(musicSource = "LOCAL_FOLDER") }
        c.radio.transport.setProblem(
            SourceProblem(
                SourceProblemKind.FOLDER_ACCESS,
                "Χάθηκε η πρόσβαση στον φάκελο. Επίλεξε ξανά φάκελο.",
                canRefolder = true,
            ),
        )
        ui.waitForIdle()
        ui.onNodeWithText("Επίλεξε ξανά φάκελο").performScrollTo().assertExists()
        shot("source_problem")
    }

    @Test
    @Config(qualifiers = "el-rGR-w600dp-h960dp-mdpi")
    fun new03_tablet600x960LivingRoomKioskDistanceView() {
        mount(onboardingDone = true)
        val dj = DjPersona(name = "Echo", startHour = 23, endHour = 7, subtitle = "Η νυχτερινή βάρδια")
        val song = TrackInfo("s1", "Κάτω απ’ την πόλη", "Νυχτερινή Γραμμή", durationMs = 220_000, progressMs = 178_000, isPlaying = true)
        val cue =
            ArmedBreak(
                armedForTrackId = "s1",
                segmentType = SegmentType.TRACK_BRIDGE,
                filePath = "",
                transcript = "Καλώς ήρθατε στο νυχτερινό Cave FM.",
                personaName = "Echo",
                llmModel = "",
                ttsModel = "",
                ttsKeyId = "",
                llmKeyId = "",
                llmMs = 0,
                ttsMs = 0,
                dspMs = 0,
                durationSec = 6f,
            )
        directorFlow().value = DirectorState(DirectorPhase.ON_AIR, song, activePersona = dj, speaking = cue)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Kiosk").performClick()
        ui.waitForIdle()
        // Tap skin switcher 3 times: 01 -> 02 -> 03 -> 04 · Σαλόνι
        ui.onNodeWithText("01 · Studio Monitor").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("02 · Pirate FM").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("03 · Vinyl").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("04 · Σαλόνι").assertExists()
        ui.onNodeWithText("Κάτω απ’ την πόλη").assertExists()
        ui.onNodeWithText("ΣΤΟΝ ΑΕΡΑ", substring = true).assertExists()
        shot("tablet_kiosk_living_room")
    }

    @Test
    fun fix05_vaultAtFontScale2xIsReadableAndInteractive() {
        mount(scale = 2.0f)
        ui.onNodeWithText("Άνοιγμα Vault").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("ENCRYPTED CREDENTIALS (AES-256-GCM)").assertExists()
        ui.onNodeWithText("Έλεγχος κλειδιών τώρα").performScrollTo().assertExists()
        shot("vault_2x")
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h640dp-mdpi")
    fun fix18_englishWizardVaultAndCompact320Clean() {
        mount()
        ui.onNodeWithText("Open Vault").assertExists()
        shot("en_wizard")
        ui.onNodeWithText("Open Vault").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Verify Keys Now").performScrollTo().assertExists()
        shot("en_vault")
        ui.onNodeWithText("Back").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Skip").performClick()
        ui.waitForIdle()
        val startBounds = ui.onNodeWithText("Start station").getUnclippedBoundsInRoot()
        val pickBounds = ui.onNodeWithText("Choose music").getUnclippedBoundsInRoot()
        assertTrue("EN Start clipped on 320x640: $startBounds", startBounds.bottom.value < 570f)
        assertTrue("EN Pick clipped on 320x640: $pickBounds", pickBounds.bottom.value < 570f)
        shot("compact_320_en")
    }
}
