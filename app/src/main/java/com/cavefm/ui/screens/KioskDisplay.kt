package com.cavefm.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.StationSettings
import com.cavefm.ui.components.AlbumWindow
import com.cavefm.ui.components.MeterBars
import com.cavefm.ui.formatClock
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.theme.amoledBurnInShift
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable fun KioskDisplay(
    vm: StationViewModel,
    state: StationUiState,
    level: Float,
    settings: StationSettings,
    hour: Int,
    time: String,
    confirm: () -> Unit,
) {
    BackHandler { vm.toggleKiosk() }
    val pager = rememberPagerState { 4 }
    val pagerScope = rememberCoroutineScope()
    var lastTap by remember { mutableLongStateOf(-1000L) }
    var controls by remember { mutableStateOf(true) }
    val window = LocalActivity.current?.window
    val active = settings.nightDim && hour < 7 && !controls && !state.outputLost
    LaunchedEffect(controls, pager.currentPage) {
        if (controls) {
            delay(6000)
            controls = false
        }
    }
    DisposableEffect(active, window) {
        val original = window?.attributes?.screenBrightness
        if (active && window != null) window.attributes = window.attributes.apply { screenBrightness = .055f }
        onDispose {
            if (active && window != null && original != null) {
                window.attributes = window.attributes.apply { screenBrightness = original }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF15283A), AbyssVoid)))) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { skin ->
            KioskPage(
                state,
                level,
                settings,
                time,
                skin,
                confirm,
                Modifier
                    .fillMaxSize()
                    .clickable {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastTap < 600) vm.toggleKiosk()
                        lastTap = now
                        controls = true
                    }.amoledBurnInShift(settings.oledBurnInProtection)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            )
        }
        if (!controls && !state.outputLost) {
            TextButton(
                onClick = vm::toggleKiosk,
                modifier = Modifier.align(Alignment.BottomEnd),
            ) { Text(stringResource(R.string.exit_kiosk)) }
        } else {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(AbyssVoid.copy(alpha = .94f))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                if (!state.outputLost) MusicControls(state, settings.musicSource, vm::skip, vm::playback)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val skinNames =
                        listOf(
                            "01 · Studio Monitor",
                            "02 · Pirate FM",
                            "03 · Vinyl",
                            stringResource(R.string.kiosk_living_room),
                        )
                    TextButton(
                        onClick = {
                            controls = true
                            pagerScope.launch { pager.animateScrollToPage((pager.currentPage + 1) % 4) }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            skinNames[pager.currentPage],
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = vm::toggleKiosk) { Text(stringResource(R.string.exit_kiosk)) }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { vm.kioskPrivate(!settings.kioskPrivate) }) {
                        Text(stringResource(if (settings.kioskPrivate) R.string.kiosk_private_on else R.string.kiosk_private_off))
                    }
                }
                if (settings.kioskPrivate) {
                    Text(
                        stringResource(R.string.kiosk_private_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                }
            }
        }
    }
}

fun phaseLabel(phase: DirectorPhase) = phase.name.replace('_', ' ')

fun phaseColor(phase: DirectorPhase) =
    when (phase) {
        DirectorPhase.ON_AIR -> BroadcastCrimson
        DirectorPhase.ARMED -> ArmedAmber
        DirectorPhase.PRE_GENERATING -> GlacialCyan
        DirectorPhase.MONITORING -> MonitoringEmerald
        DirectorPhase.STOPPED -> TextMuted
    }

@Composable internal fun KioskPage(
    state: StationUiState,
    level: Float,
    settings: StationSettings,
    time: String,
    skin: Int,
    confirm: () -> Unit,
    modifier: Modifier,
) {
    // NEW-03: 4th Living Room distance skin — large contrast type readable at 3 m.
    if (skin == 3) {
        LivingRoomKioskPage(state, settings, time, confirm, modifier)
        return
    }
    BoxWithConstraints(modifier) {
        val wide = maxWidth > maxHeight
        val short = maxHeight < 430.dp
        val art: @Composable (Modifier) -> Unit = { mod ->
            when {
                state.outputLost -> MeterBars(0f, mod)
                skin == 1 -> AnalogDial(level, state, settings, mod)
                skin == 2 -> AlbumWindow(state.currentTrack?.albumArtUrl, mod.clip(CircleShape), offlineStrict = settings.offlineStrict)
                else -> StageVisual(state, level, mod, offlineStrict = settings.offlineStrict)
            }
        }
        val headline: @Composable () -> Unit = {
            StageTitle(state, settings, true)
            if (!state.outputLost && skin == 0 && state.speaking == null) {
                state.currentTrack?.let { track ->
                    ProgressRail(track, rememberInterpolatedProgressMs(track), settings.formatClock.pregenTriggerRatio)
                    Text(
                        localizedPhase(state.phase) + "  /  " + formatClock(track.durationMs),
                        color = phaseColor(state.phase),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (state.outputLost) {
                Button(onClick = confirm) { Text(stringResource(R.string.confirm_route)) }
            } else if (!short) {
                // NEW-03: Private shared screen omits personal messages & transcripts from both UI and TalkBack tree.
                if (!settings.kioskPrivate) {
                    (state.speaking?.transcript ?: state.lastQuote)?.let {
                        Text("«" + it + "»", maxLines = 3, overflow = TextOverflow.Ellipsis, color = TextMuted)
                    }
                }
                HorizontalDivider(color = StoneBorderDark)
                state.activePersona?.let { Text(it.name + "  ·  " + it.subtitle, color = TextMuted) }
            }
        }
        if (wide) {
            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (!state.outputLost) {
                    Box(Modifier.weight(.85f), contentAlignment = Alignment.Center) {
                        art(if (skin == 2) Modifier.size(240.dp) else Modifier.fillMaxWidth().aspectRatio(1.7f))
                    }
                }
                Column(
                    Modifier.weight(1.25f).verticalScroll(rememberScrollState()).padding(bottom = 64.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StageHeader(settings, state, time)
                    headline()
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 64.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                StageHeader(settings, state, time)
                if (!short && !state.outputLost) {
                    art(
                        if (skin ==
                            2
                        ) {
                            Modifier.size(240.dp).align(Alignment.CenterHorizontally)
                        } else {
                            Modifier.fillMaxWidth().height(180.dp)
                        },
                    )
                }
                headline()
            }
        }
    }
}
