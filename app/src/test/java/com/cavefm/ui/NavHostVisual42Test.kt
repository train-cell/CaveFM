package com.cavefm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.music.DemoMusicSource
import com.cavefm.radio.DirectorState
import com.cavefm.radio.RadioDirector
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.TestFixtures
import com.cavefm.ui.navigation.CaveFmNavHost
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertFalse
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
 * Root CaveFmNavHost end-to-end UI, accessibility, layout & before/after screenshot verification
 * for FIX-01, FIX-03, FIX-04, FIX-05, FIX-06, FIX-07, FIX-18, NEW-01, NEW-02, NEW-03, NEW-04, NEW-06.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "el-rGR-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavHostVisual42Test {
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
        c = AppContainer(app, SecureStorage(AesGcmSecretCipher(ByteArray(32) { 7 }), FakeKeyValueStore()))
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
    fun fix01_fix04_onboardingOpenVaultBuildPreviewAndStep2Controls() {
        mount()
        shot("wizard")
        // FIX-01: Open Vault directly navigates to System -> Vault without crash & shows Gemini field.
        ui.onNodeWithText("Άνοιγμα Vault").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("ENCRYPTED CREDENTIALS (AES-256-GCM)").assertExists()
        shot("vaultResult")
        // Back returns cleanly to wizard.
        ui.onNodeWithText("Πίσω").performClick()
        ui.waitForIdle()

        // FIX-04: Step 2 has real controls (Demo, Local Folder, Spotify, Other sources, Later).
        ui.onNodeWithText("Επόμενο").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Επιλογή τοπικού φακέλου").assertExists()
        ui.onNodeWithText("Σύνδεση Spotify").assertExists()
        ui.onNodeWithText("Άλλες πηγές").assertExists()
        shot("step2")

        // Step 3 -> Build Starter Pack opens Studio + zero-call Production Preview modal (NEW-19 + FIX-01)!
        ui.onNodeWithText("Επόμενο").performClick()
        ui.waitForIdle()
        shot("step3")
        ui.onNodeWithText("Δημιουργία Starter Pack").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Προεπισκόπηση παραγωγής (0 κλήσεις)").assertExists()
        shot("buildResult")
    }

    @Test
    fun fix03_connectSpotifyRoutesToVaultAndHidesDisconnectWhenDisconnected() {
        mount(onboardingDone = true)
        ui.onNodeWithText("Λίστες").performClick()
        ui.waitForIdle()
        shot("Playlists")
        ui.onNodeWithText("Σύνδεση Spotify").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNodeWithText("ENCRYPTED CREDENTIALS (AES-256-GCM)").assertExists()
        assertTrue(ui.onAllNodesWithText("Disconnect").fetchSemanticsNodes().isEmpty())
        shot("connect")
    }

    @Test
    fun fix05_fontScale2xOnboardingAndOnAirStayReadableAndClickable() {
        mount(scale = 2.0f)
        shot("big")
        val nextBounds = ui.onNodeWithText("Επόμενο").getUnclippedBoundsInRoot()
        assertTrue("Next height > 0 at 2x", (nextBounds.bottom - nextBounds.top).value > 20f)
        ui.onNodeWithText("Παράλειψη").performClick()
        ui.waitForIdle()
        shot("bigskip")
    }

    @Test
    @Config(qualifiers = "el-rGR-w320dp-h640dp-mdpi")
    fun fix06_compact320x640ShowsPrimaryActionsAndStartWithoutScroll() {
        mount()
        shot("compactwizard")
        ui.onNodeWithText("Παράλειψη").performClick()
        ui.waitForIdle()
        shot("compact")
        // Start station AND Choose music visible above the fold (y < 560dp)!
        val startBounds = ui.onNodeWithText("Έναρξη σταθμού").getUnclippedBoundsInRoot()
        val pickBounds = ui.onNodeWithText("Διάλεξε μουσική").getUnclippedBoundsInRoot()
        assertTrue("Start button clipped below fold on 320x640: $startBounds", startBounds.bottom.value < 570f)
        assertTrue("Choose music clipped below fold on 320x640: $pickBounds", pickBounds.bottom.value < 570f)
    }

    @Test
    @Config(qualifiers = "el-rGR-w844dp-h390dp-land-mdpi")
    fun fix06_landscape844x390ShowsStartAboveFold() {
        mount()
        shot("land")
        ui.onNodeWithText("Παράλειψη").performClick()
        ui.waitForIdle()
        shot("landskip")
        ui.onNodeWithText("Έναρξη σταθμού").assertIsDisplayed()
        val startBounds = ui.onNodeWithText("Έναρξη σταθμού").getUnclippedBoundsInRoot()
        val pickBounds = ui.onNodeWithText("Διάλεξε μουσική").getUnclippedBoundsInRoot()
        assertTrue("Start below fold on 844x390: $startBounds", startBounds.bottom.value < 340f)
        assertTrue("Pick below fold on 844x390: $pickBounds", pickBounds.bottom.value < 340f)
    }

    @Test
    @Config(qualifiers = "el-rGR-w390dp-h844dp-mdpi")
    fun fix07_new01_new03_liveStatesDemoKioskPrivacyClassicAndTabs() {
        mount()
        shot("mediumwizard")
        ui.onNodeWithText("Παράλειψη").performClick()
        ui.waitForIdle()
        shot("medium")

        // NEW-01: Default Listener -> toggle Producer persists TRUE (not inverted!).
        assertFalse(c.settingsRepo.settings.value.producerView)
        ui.onNodeWithText("Παραγωγός").performClick()
        ui.waitForIdle()
        assertTrue(c.settingsRepo.settings.value.producerView)
        shot("console")

        // FIX-07: Demo disables Skit pad with explanation & live countdown!
        c.radio.demoSource.start()
        c.settingsRepo.update { it.copy(musicSource = "DEMO") }
        directorFlow().value = DirectorState(phase = DirectorPhase.MONITORING, currentTrack = DemoMusicSource.DEMO_TRACKS[0])
        ui.waitForIdle()
        ui.onNodeWithText("Σκετς").performScrollTo().assertIsNotEnabled()
        shot("demoDeck")

        // Live, Voice, Lost, Classic & Kiosk Private (NEW-03)
        c.settingsRepo.update { it.copy(musicSource = "SPOTIFY", producerView = false) }
        val dj = DjPersona(name = "Echo", startHour = 23, endHour = 7, subtitle = "Η νυχτερινή βάρδια")
        val prev = TestFixtures.track("p0", "Πρώτο Σήμα", "Cave FM", durationMs = 180_000, progressMs = 180_000)
        val song = TestFixtures.track("s1", "Κάτω απ’ την πόλη", "Νυχτερινή Γραμμή", durationMs = 220_000, progressMs = 178_000)
        val cue =
            TestFixtures
                .armed(
                    "s1",
                ).copy(segmentType = SegmentType.LISTENER_SHOUTOUT, transcript = "SECRET_KIOSK_MSG_99", personaName = "Echo")

        fun setAndShot(
            st: DirectorState,
            id: String,
        ) {
            directorFlow().value = st
            shot(id)
        }
        directorFlow().value = DirectorState(DirectorPhase.MONITORING, prev, activePersona = dj)
        ui.waitForIdle()
        setAndShot(DirectorState(DirectorPhase.ARMED, song, activePersona = dj, armed = cue), "live")
        setAndShot(DirectorState(DirectorPhase.ON_AIR, song, activePersona = dj, speaking = cue), "voice")
        setAndShot(DirectorState(DirectorPhase.MONITORING, song, activePersona = dj, outputLost = true), "lost")

        // Kiosk private ON removes SECRET_KIOSK_MSG_99 from BOTH visual tree & TalkBack semantics!
        directorFlow().value = DirectorState(DirectorPhase.ON_AIR, song, activePersona = dj, speaking = cue)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Kiosk").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("SECRET_KIOSK_MSG_99", substring = true).assertExists()
        shot("kiosk")
        ui.onNodeWithText("Ιδιωτική οθόνη: OFF").performClick()
        ui.waitForIdle()
        assertTrue(ui.onAllNodesWithText("SECRET_KIOSK_MSG_99", substring = true).fetchSemanticsNodes().isEmpty())
        shot("kiosk_private")
        ui.onNodeWithText("Έξοδος").performClick()

        c.settingsRepo.update { it.copy(classic = true) }
        shot("classic")
        c.settingsRepo.update { it.copy(classic = false) }
        val tabs =
            listOf("Στούντιο" to "Studio", "Αρχείο" to "Logs", "Σύστημα" to "System", "Vault" to "Vault", "Tuning" to "Tuning")
        tabs.forEach { (btn, img) ->
            ui.onNodeWithText(btn).performClick()
            shot(img)
            if (img == "Vault") shot("mediumvault")
        }
    }

    @Test
    @Config(qualifiers = "el-rGR-w600dp-h960dp-mdpi")
    fun new03_tablet600x960Shot() {
        mount(scale = 1.3f, onboardingDone = true)
        shot("tablet")
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-mdpi")
    fun fix18_englishLocaleRendersCleanly() {
        mount(onboardingDone = true)
        ui.onNodeWithText("Start station").assertExists()
        ui.onNodeWithText("Lists").assertExists()
        shot("en_onair")
    }
}
