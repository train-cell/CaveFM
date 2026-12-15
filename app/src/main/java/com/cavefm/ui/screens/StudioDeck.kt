package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.ui.canTrigger
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.components.TactilePad
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StationViewModel

@Composable fun BroadcasterStrip(
    vm: StationViewModel,
    state: StationUiState,
    personas: List<DjPersona>,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CaveChip(stringResource(R.string.auto_shift), state.broadcasterOverride == null) { vm.setBroadcaster(null) }
        personas.filter { it.enabled }.forEach { dj ->
            CaveChip(dj.name, state.broadcasterOverride == dj.name) { vm.setBroadcaster(dj.name) }
        }
    }
    state.activePersona?.let {
        Text(
            it.name + "  ·  " + it.voiceName + "  /  " + it.fxPreset.name.replace('_', ' '),
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioDeck(
    vm: StationViewModel,
    state: StationUiState,
    pendingShoutouts: Int = 0,
) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    var sender by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    val enabled = state.canTrigger()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TactilePad(stringResource(R.string.force_break), Modifier.weight(1f), enabled, BroadcastCrimson, vm::forceBreak)
            TactilePad(stringResource(R.string.stinger), Modifier.weight(1f), enabled, GlacialCyan, vm::dropStinger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TactilePad(stringResource(R.string.skit), Modifier.weight(1f), enabled, ArmedAmber, vm::playSkit)
            val badge = if (pendingShoutouts > 0)"  ·  $pendingShoutouts" else ""
            TactilePad(
                stringResource(R.string.shoutout) + badge,
                Modifier.weight(1f),
                !state.sending,
                MonitoringEmerald,
            ) {
                sheet = true
            }
        }
        if (state.phase == DirectorPhase.PRE_GENERATING) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.shoutout), style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(sender, {
                    sender = it.take(60)
                }, Modifier.fillMaxWidth(), enabled = !state.sending, singleLine = true, label = { Text(stringResource(R.string.sender)) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.roast_day, R.string.roast_traffic, R.string.roast_friends).forEach {
                        val label = stringResource(it)
                        CaveChip(label, false) { if (!state.sending) message = (message + " " + label).trim().take(240) }
                    }
                }
                OutlinedTextField(message, {
                    message =
                        it.take(
                            240,
                        )
                }, Modifier.fillMaxWidth(), enabled = !state.sending, minLines = 2, label = {
                    Text(
                        stringResource(R.string.message) + "  ${message.length}/240",
                    )
                })
                state.shoutoutError?.let { Text(it, color = BroadcastCrimson) }
                Button(onClick = {
                    vm.sendShoutout(sender, message) {
                        message = ""
                        sheet = false
                    }
                }, enabled = message.isNotBlank() && !state.sending, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.enqueue))
                }
                if (state.lastShoutoutId > 0L) {
                    TextButton(onClick = { vm.undoLastShoutout() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.undo_shoutout))
                    }
                }
            }
        }
    }
}
