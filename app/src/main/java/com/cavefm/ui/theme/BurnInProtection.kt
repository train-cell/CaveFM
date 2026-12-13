package com.cavefm.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * AMOLED burn-in protection for the 24/7 kiosk display: every 60 seconds the
 * whole console drifts by ±6.dp (alternating direction) with a smooth 2 s
 * ease, so static chrome never burns the same pixels in.
 */
fun Modifier.amoledBurnInShift(enabled: Boolean): Modifier =
    composed {
        if (!enabled) return@composed this
        var direction by remember { mutableFloatStateOf(1f) }
        val animated by animateFloatAsState(
            targetValue = direction,
            animationSpec = tween(durationMillis = 2000),
            label = "burnInShift",
        )
        LaunchedEffect(Unit) {
            while (true) {
                delay(60_000)
                direction = -direction
            }
        }
        val offsetPx = with(LocalDensity.current) { 6.dp.toPx() }
        layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(
                    (animated * offsetPx).toInt(),
                    (animated * offsetPx * 0.5f).toInt(),
                )
            }
        }
    }
