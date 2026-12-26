package com.cavefm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.StationAlert
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BasaltSurface
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MineralGraphite
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.StoneSpecularRim
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import java.util.Locale

@Composable
fun ScreenHeading(
    title: String,
    subtitle: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SectionLabel(
    text: String,
    trailing: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        trailing?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary) }
    }
}

/** Carved-stone 3D bevel card with overhead specular rim gradient. */
@Composable
fun CaveCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val rimBrush = Brush.verticalGradient(listOf(StoneSpecularRim, StoneBorderDark))
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, rimBrush),
        colors = CardDefaults.cardColors(containerColor = BasaltSurface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun KeyValue(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun StatePill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.secondary,
) {
    val tint = if (active) activeColor else MaterialTheme.colorScheme.outline
    Surface(
        modifier = modifier,
        color = tint.copy(alpha = 0.16f),
        contentColor = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Global actionable alert strip prioritized by severity (`UI-11`). */
@Composable
fun AlertBanner(
    alerts: List<StationAlert>,
    onInspect: () -> Unit,
    onFix: ((StationAlert) -> Unit)? = null,
) {
    val top = alerts.minByOrNull { alertPriority(it) } ?: return
    val (text, fixLabel) =
        when (top) {
            is StationAlert.ThermalCritical ->
                "THERMAL CRITICAL: ${String.format(Locale.US, "%.1f", top.tempC)}°C — unplug charger now!" to "Check"
            is StationAlert.BluetoothDisconnected -> "BT SPEAKER DISCONNECTED — voice output halted" to "BT Settings"
            is StationAlert.SpotifyReauthRequired -> "SPOTIFY REAUTH REQUIRED — reconnect in System" to "Reconnect"
            is StationAlert.KeyInvalid -> "GEMINI KEY QUARANTINED: ${top.keyId}" to "Verify Keys"
            is StationAlert.AllProvidersExhausted -> "ALL AI PROVIDERS EXHAUSTED (${top.attempts} attempts)" to "Vault"
            is StationAlert.DiskLow -> "LOW DISK SPACE: ${top.freeMb} MB free" to "Clear Cache"
            is StationAlert.ThermalWarning ->
                "THERMAL WARNING: ${String.format(Locale.US, "%.1f", top.tempC)}°C — switch to slow charger" to "Health"
        }
    val tint =
        if (top is StationAlert.ThermalCritical || top is StationAlert.ThermalWarning || top is StationAlert.KeyInvalid) {
            BroadcastCrimson
        } else {
            ArmedAmber
        }
    Surface(
        color = tint.copy(alpha = 0.18f),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onInspect),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.Warning, null, tint = tint, modifier = Modifier.size(16.dp))
            Text(
                text,
                color = tint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                fixLabel,
                color = tint,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(tint.copy(alpha = 0.16f))
                        .clickable { onFix?.invoke(top) ?: onInspect() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun alertPriority(alert: StationAlert): Int =
    when (alert) {
        is StationAlert.ThermalCritical -> 0
        is StationAlert.BluetoothDisconnected -> 1
        is StationAlert.SpotifyReauthRequired -> 2
        is StationAlert.KeyInvalid -> 3
        is StationAlert.AllProvidersExhausted -> 4
        is StationAlert.DiskLow -> 5
        is StationAlert.ThermalWarning -> 6
    }

/** Persistent Spotify-style Mini On-Air Bar shown on secondary tabs when running. */
@Composable
fun MiniOnAirBar(
    state: StationUiState,
    onOpenOnAir: () -> Unit,
    onStop: () -> Unit,
) {
    if (state.phase == DirectorPhase.STOPPED) return
    val accent = if (state.phase == DirectorPhase.ON_AIR) BroadcastCrimson else GlacialCyan
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clickable(onClick = onOpenOnAir),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StoneSpecularRim),
        color = MineralGraphite,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.GraphicEq, null, tint = accent, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.currentTrack?.displayName ?: "Cave FM 108.8",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${state.activePersona?.name ?: "Auto"} • ${com.cavefm.ui.screens.localizedPhase(state.phase)}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextMuted,
                )
            }
            IconButton(onClick = onStop, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Stop, "Stop station", tint = BroadcastCrimson)
            }
        }
    }
}

@Composable
fun SpacerRow() = Spacer(Modifier.width(4.dp))
