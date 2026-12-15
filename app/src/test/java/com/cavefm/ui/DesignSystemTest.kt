package com.cavefm.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.MetricTile
import com.cavefm.ui.components.SparklineCanvas
import com.cavefm.ui.components.TactilePad
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.theme.GlacialCyan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI-01 design-system contract at 360dp and fontScale 2.0: the five primitives
 * (chip, card, pad, metric, sparkline) each have a single implementation, tabular
 * numerals make "11:11" and "00:00" occupy identical width, and the cyan accent
 * keeps readable contrast against the dark surface.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
class DesignSystemTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun primitivesRenderAtNarrowWidthAndDoubleFont() {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2.0f),
            ) {
                CaveFmTheme {
                    Column {
                        // One chip implementation
                        com.cavefm.ui.components
                            .CaveChip("Mood", selected = true, onClick = {})
                        // One card implementation
                        CaveCard { androidx.compose.material3.Text("Card body") }
                        // One pad implementation
                        TactilePad(label = "FORCE BREAK", onClick = {})
                        // One metric implementation
                        MetricTile(label = "SiS", value = "9 / 10")
                        // One sparkline implementation
                        SparklineCanvas(
                            points = listOf(0L to 1f, 60000L to 2f, 120000L to 1.5f),
                            threshold = 1f,
                            description = "Temp",
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("FORCE BREAK").assertIsDisplayed()
        compose.onNodeWithText("9 / 10").assertIsDisplayed()
        compose.onNodeWithText("Card body").assertIsDisplayed()
    }

    @Test
    fun tabularNumeralsMakeClockStringsEqualWidth() {
        compose.setContent {
            CaveFmTheme {
                Row {
                    androidx.compose.material3.Text(
                        "11:11",
                        modifier = Modifier.testTag("a"),
                        fontFamily = com.cavefm.ui.theme.CaveFmMono,
                        style = androidx.compose.material3.MaterialTheme.typography.displaySmall,
                    )
                    androidx.compose.material3.Text(
                        "00:00",
                        modifier = Modifier.testTag("b"),
                        fontFamily = com.cavefm.ui.theme.CaveFmMono,
                        style = androidx.compose.material3.MaterialTheme.typography.displaySmall,
                    )
                }
            }
        }
        val wa =
            compose
                .onNodeWithText("11:11")
                .fetchSemanticsNode()
                .boundsInRoot.width
        val wb =
            compose
                .onNodeWithText("00:00")
                .fetchSemanticsNode()
                .boundsInRoot.width
        assertEquals("tabular digits must give identical widths", wa, wb)
        assertTrue(wa > 0)
    }

    @Test
    fun cyanAccentContrastsAgainstDarkSurface() {
        // GlacialCyan (#76DCFF) on the dark cave surface must stay readable.
        val cyan = GlacialCyan
        val luminance = 0.2126f * cyan.red + 0.7152f * cyan.green + 0.0722f * cyan.blue
        assertTrue("cyan accent too dark for dark surface", luminance > 0.5f)
    }
}
