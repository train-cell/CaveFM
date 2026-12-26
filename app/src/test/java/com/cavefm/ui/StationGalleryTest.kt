package com.cavefm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.data.db.TelemetrySampleEntity
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.domain.model.TrackInfo
import com.cavefm.ui.screens.AirContent
import com.cavefm.ui.screens.HealthSummary
import com.cavefm.ui.screens.KioskPage
import com.cavefm.ui.screens.ProgramPreview
import com.cavefm.ui.screens.ShiftStrip
import com.cavefm.ui.screens.StageHeader
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationUiState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Deterministic JVM Visual Gallery & Golden Diff Sensitivity Suite (`BE-12` / `A30`).
 * Renders all 6 scene groups across 360×800, 844×390 (landscape), 600×960 (tablet)
 * and font scales 1.0 / 1.3 / 2.0 with fixed time 23:42 and Echo 23–07 fixtures.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "el-rGR-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StationGalleryTest {
    private val song =
        TrackInfo(
            "sample",
            "Κάτω απ’ την πόλη",
            "Νυχτερινή Γραμμή",
            durationMs = 220000,
            progressMs = 178000,
            isPlaying = true,
            shuffle = true,
            repeatMode = "off",
        )
    private val echo = DjPersona(name = "Echo", startHour = 23, endHour = 7, subtitle = "Η νυχτερινή βάρδια")
    private val cue =
        ArmedBreak(
            song.id,
            segmentType = SegmentType.LISTENER_SHOUTOUT,
            filePath = "",
            transcript = "Για όποιον πρόλαβε το τελευταίο λεωφορείο κι ακόμα δεν θέλει να γυρίσει σπίτι.",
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
    private val armed = StationUiState(DirectorPhase.ARMED, song, activePersona = echo, armed = cue)

    @Test
    fun allSixGalleryGroupsAndFormFactorsRenderCleanly() {
        val mic = armed.copy(phase = DirectorPhase.ON_AIR, armed = null, speaking = cue)
        val fallback = mic.copy(speaking = cue.copy(segmentType = SegmentType.OFFLINE_FALLBACK, transcript = "Cave FM 108.8"))
        val routeLost = armed.copy(outputLost = true, armed = null)
        val idle = StationUiState()
        val playing = armed.copy(phase = DirectorPhase.MONITORING, armed = null)

        // Group 1-4: On Air states at 390x844 (Artifact reference size) and 360x800 narrow
        listOf("armed" to armed, "voice" to mic, "fallback" to fallback, "route" to routeLost, "idle" to idle, "playing" to playing)
            .forEach { (name, st) ->
                render(name, 360, 800, 1.0f) { AirContent(st, StationSettings(), "23:42  EET", 0.4f, "BT  ·  Studio Monitor", 1, 178000) }
            }

        // Landscape 844x390, Tablet 600x960, and large accessibility font scales 1.3x / 2.0x
        render("landscape_844x390", 844, 390, 1.0f) {
            AirContent(armed, StationSettings(), "23:42  EET", 0.3f, "BT  ·  Studio Monitor", 1, 178000)
        }
        render("tablet_600x960", 600, 960, 1.3f) {
            AirContent(armed, StationSettings(), "23:42  EET", 0.3f, "BT  ·  Studio Monitor", 1, 178000)
        }
        render("narrow_font2x", 360, 800, 2.0f) {
            AirContent(armed, StationSettings(), "23:42  EET", 0.3f, "BT  ·  Studio Monitor", 1, 178000)
        }
        render("compact_320x640", 320, 640, 1.0f) {
            AirContent(idle, StationSettings(), "23:42  EET", 0.0f, "Phone", 0, 0)
        }
        render("kiosk_living_room_tablet", 600, 960, 1.0f) {
            KioskPage(mic, 0.4f, StationSettings(), "23:42  EET", 3, {}, Modifier.fillMaxSize())
        }
        render("kiosk_private_mode", 390, 844, 1.0f) {
            KioskPage(mic, 0.4f, StationSettings(kioskPrivate = true), "23:42  EET", 0, {}, Modifier.fillMaxSize())
        }

        // Group 5: Studio Shift Map
        render("studio_shifts", 390, 600, 1.0f) { ShiftStrip(DefaultStationBible.defaultPersonas) }

        // Group 6: System Health summary & sparklines
        val now = 1_750_000_000_000L
        val events =
            List(10) { i ->
                BreakEvent(
                    "b$i",
                    now - (10 - i) * 300_000L,
                    "aired",
                    true,
                    "TRACK_BRIDGE",
                    now - (10 - i) * 300_000L + 4000,
                    now,
                    now,
                    "live",
                    3000,
                )
            }
        val samples =
            List(6) { i ->
                TelemetrySampleEntity(
                    sampledAtEpochMs = now - (6 - i) * 900_000L,
                    batteryPct = 80,
                    batteryTempC = 24f + i,
                    diskFreeMb = 5000,
                    memoryRssMb = 160,
                    pregenP95Ms = 4500,
                )
            }
        render("system_health", 390, 844, 1.0f) { HealthSummary(now, events, samples, TelemetrySnapshot()) }
        val settings = StationSettings()
        val queue = listOf(ShoutoutEntity(1, now, "Νίκος", "Για το τελευταίο λεωφορείο", null))
        val panels = listOf("music" to armed, "mic" to mic, "local" to fallback, "route" to routeLost)
        panels.forEach { (id, st) ->
            val time = "23:42  EET"
            render("air_$id") { AirContent(st, settings, time, 0.4f, "BT  ·  Studio Monitor", 1, 178000) }
            render("kiosk_$id") { KioskPage(st, 0.4f, settings, time, 0, {}, Modifier.fillMaxSize()) }
            render("studio_$id") { ProgramPreview(st, settings, time, 23, DefaultStationBible.defaultPersonas, queue, 8, 178000, {}, {}) }
            val rows =
                events.mapIndexed { i, e ->
                    val ms = listOf(3400, 4000, 3850, 3700, 10200, 5400, 3100, 2900, 4200, 3000)[i].toLong()
                    e.copy(
                        readyMs = e.startedMs + ms,
                        llmMs = 1200,
                        ttsMs = ms - 1300,
                        dspMs = 100,
                        source = if (i == 0 && id == "local")"fallback" else e.source,
                        reason = if (i == 0 && id == "local")"tts_timeout" else null,
                    )
                }
            render("health_$id") {
                StageHeader(settings, st, time)
                HealthSummary(now, rows, samples, TelemetrySnapshot(), st)
            }
        }
    }

    @Test
    fun pixelDiffDetectsDeliberateTitleMutation() {
        val baseline =
            render("diff_base", 390, 844, 1.0f) {
                AirContent(armed, StationSettings(), "23:42  EET", 0f, "BT  ·  Studio Monitor", 1, 178000)
            }
        val mutatedState = armed.copy(currentTrack = song.copy(name = "Διαφορετικός Τίτλος"))
        val mutated =
            render("diff_mutated", 390, 844, 1.0f) {
                AirContent(mutatedState, StationSettings(), "23:42  EET", 0f, "BT  ·  Studio Monitor", 1, 178000)
            }
        val diffRatio = pixelDiffRatio(baseline, mutated)
        assertTrue("Expected pixel diff > 0.001 when title changes, got $diffRatio", diffRatio > 0.001f)
    }

    private fun pixelDiffRatio(
        a: Bitmap,
        b: Bitmap,
    ): Float {
        var diff = 0
        var total = 0
        for (y in 0 until a.height step 2) {
            for (x in 0 until a.width step 2) {
                total++
                if (a.getPixel(x, y) != b.getPixel(x, y)) diff++
            }
        }
        return if (total == 0) 0f else diff.toFloat() / total
    }

    private fun render(
        name: String,
        width: Int = 390,
        height: Int = 844,
        fontScale: Float = 1.0f,
        content: @Composable () -> Unit,
    ): Bitmap {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val view = ComposeView(activity)
        activity.setContentView(view)
        view.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                CaveFmTheme {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(0f to Color(0xFF15283A), .64f to Color(0xFF080D14)))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        content()
                    }
                }
            }
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/gallery").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uniqueColors =
            (0 until height step 3)
                .flatMap { y ->
                    (0 until width step 3).map { x -> bitmap.getPixel(x, y) }
                }.distinct()
                .size
        assertTrue("Expected rich render for $name, got $uniqueColors colors", uniqueColors > 120)
        controller.pause().stop().destroy()
        return bitmap
    }
}
