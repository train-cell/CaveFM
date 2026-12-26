package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.maskCredential
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

/** FIX-03 & FIX-05: Responsive Vault card — stacked actions when narrow, Disconnect only when connected. */
@Composable
internal fun VaultCredentialsCard(
    vaultFocus: String?,
    newKey: String,
    onNewKey: (String) -> Unit,
    geminiKeys: List<String>,
    geminiRequester: FocusRequester,
    spotifyRequester: FocusRequester,
    clientIdInput: String,
    onClientId: (String) -> Unit,
    spotifyClientId: String,
    spotifyConnected: Boolean,
    spotifyUserName: String?,
    spotifyAuthError: String?,
    onAddGeminiKey: (String) -> Unit,
    onRemoveGeminiKey: (String) -> Unit,
    onSaveSpotifyClientId: (String) -> Unit,
    onConnectSpotify: (String, Boolean) -> Unit,
    onDisconnectSpotify: () -> Unit,
) {
    CaveCard {
        Text("ENCRYPTED CREDENTIALS (AES-256-GCM)", style = MaterialTheme.typography.labelLarge, color = TextMuted)
        if (vaultFocus == "spotify") {
            Text(
                stationCopy(
                    "Βάλε το Spotify Client ID (PKCE) για να ξεκινήσει η σύνδεση.",
                    "Enter your Spotify Client ID (PKCE) to start authorization.",
                ),
                color = GlacialCyan,
                fontSize = 12.sp,
            )
        } else if (vaultFocus == "gemini") {
            Text(
                stationCopy(
                    "Πρόσθεσε ένα κλειδί Gemini για ζωντανές εκφωνήσεις DJ.",
                    "Add a Gemini API key to enable live DJ scripts and voice.",
                ),
                color = GlacialCyan,
                fontSize = 12.sp,
            )
        }
        OutlinedTextField(
            value = newKey,
            visualTransformation = PasswordVisualTransformation(),
            onValueChange = onNewKey,
            label = { Text("Add Gemini API Key (header-only auth)") },
            modifier = Modifier.fillMaxWidth().focusRequester(geminiRequester),
            singleLine = true,
        )
        Button(
            enabled = newKey.isNotBlank(),
            onClick = { onAddGeminiKey(newKey.trim()) },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Add Key") }
        geminiKeys.forEachIndexed { idx, raw ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("key_$idx  ${maskCredential(raw)}", fontSize = 12.sp, color = TextMuted, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRemoveGeminiKey(raw) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Remove", color = BroadcastCrimson)
                }
            }
        }
        OutlinedTextField(
            value = clientIdInput,
            onValueChange = onClientId,
            label = { Text("Spotify Client ID (PKCE, no secret)") },
            modifier = Modifier.fillMaxWidth().focusRequester(spotifyRequester),
            singleLine = true,
            trailingIcon = { TextButton(onClick = { onSaveSpotifyClientId(clientIdInput) }) { Text("Save") } },
        )
        if (spotifyClientId.isNotBlank()) {
            Text("Saved Client ID: ${maskCredential(spotifyClientId)}", fontSize = 11.sp, color = MonitoringEmerald)
        }
        Text("Redirect URI: cavefm://spotify-callback", fontSize = 11.sp, color = TextMuted)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 360.dp
            val btnMod = if (narrow) Modifier.fillMaxWidth().heightIn(min = 48.dp) else Modifier.heightIn(min = 48.dp)
            val actions: @Composable () -> Unit = {
                if (!spotifyConnected) {
                    Button(
                        onClick = { onConnectSpotify(clientIdInput, true) },
                        enabled = clientIdInput.isNotBlank(),
                        modifier = btnMod,
                    ) { Text("Connect (App)") }
                    TextButton(
                        onClick = { onConnectSpotify(clientIdInput, false) },
                        enabled = clientIdInput.isNotBlank(),
                        modifier = btnMod,
                    ) { Text("Browser") }
                } else {
                    Button(onClick = onDisconnectSpotify, modifier = btnMod) { Text("Disconnect") }
                }
            }
            if (narrow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
            }
        }
        Text(
            if (spotifyConnected) "Spotify: connected${spotifyUserName?.let { " ($it)" }.orEmpty()}" else "Spotify: not connected",
            fontSize = 12.sp,
            color = if (spotifyConnected) MonitoringEmerald else TextMuted,
        )
        spotifyAuthError?.let { err -> Text("Auth error: $err", fontSize = 11.sp, color = BroadcastCrimson) }
    }
}
