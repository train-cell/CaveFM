package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.ui.components.StudioCard
import com.cavefm.ui.theme.CavernCobalt
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.OnAirCrimson
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel

/** Horizontal broadcaster override selector strip + active DJ metadata line. */
@Composable
fun BroadcasterStrip(
    vm: StationViewModel,
    state: StationUiState,
    personas: List<DjPersona>,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            BroadcasterChip("Auto (Shift)", state.broadcasterOverride == null) { vm.setBroadcaster(null) }
        }
        items(personas) { persona ->
            BroadcasterChip(persona.name, state.broadcasterOverride == persona.name) { vm.setBroadcaster(persona.name) }
        }
    }
    state.activePersona?.let {
        Text(
            "DJ: ${it.name} (${it.voiceName}) • ${it.fxPreset.name}",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = TextMuted,
        )
    }
}

@Composable
private fun BroadcasterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) CavernCobalt.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (selected) GlacialCyan else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            fontSize = 13.sp,
        )
    }
}

/**
 * Instant Studio Deck: Force Break / Drop Stinger / Play Skit buttons plus
 * the 240-char-validated Send Live Shoutout / Roast box.
 */
@Composable
fun StudioDeck(
    vm: StationViewModel,
    state: StationUiState,
    pendingShoutouts: Int = 0,
) {
    var sender by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    StudioCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("INSTANT STUDIO DECK", style = MaterialTheme.typography.labelLarge, color = TextMuted)
            if (pendingShoutouts > 0) {
                Text(
                    "$pendingShoutouts QUEUED",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = GlacialCyan,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckButton("Force Break", Icons.Default.Mic, Modifier.weight(1f)) { vm.forceBreak() }
            DeckButton("Stinger", Icons.Default.GraphicEq, Modifier.weight(1f)) { vm.dropStinger() }
            DeckButton("Skit", Icons.Default.MusicNote, Modifier.weight(1f)) { vm.playSkit() }
        }
        if (state.phase == DirectorPhase.PRE_GENERATING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text("Generating live break…", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = GlacialCyan)
        }
        OutlinedTextField(
            value = sender,
            onValueChange = { sender = it },
            label = { Text("Sender") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = message,
            onValueChange = { if (it.length <= 240) message = it },
            label = { Text("Shoutout / Roast (${message.length}/240)") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        state.shoutoutError?.let { Text(it, color = OnAirCrimson, fontSize = 12.sp) }
        Button(
            onClick = {
                if (vm.sendShoutout(sender, message)) {
                    message = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("SEND TO NEXT TRANSITION") }
    }
}

@Composable
private fun DeckButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(16.dp))
            Text(label, fontSize = 10.sp)
        }
    }
}
