package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted

/**
 * Guided 3-step First-Run Onboarding Wizard (`UI-12` / `A04` / `FEA-06`).
 * Supports zero-network 60s Instant Demo, Skip, Back, and relaunch from System.
 */
@Composable
fun OnboardingWizard(
    hasKeys: Boolean,
    spotifyConnected: Boolean,
    onStartDemo: () -> Unit,
    onOpenVault: () -> Unit,
    onBuildStarterAssets: () -> Unit,
    onComplete: () -> Unit,
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    Surface(color = AbyssVoid.copy(alpha = 0.96f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("CAVE FM · STEP ${step + 1} / 3", style = MaterialTheme.typography.labelLarge, color = GlacialCyan)
                TextButton(onClick = onComplete) { Text("Skip") }
            }
            CaveCard {
                when (step) {
                    0 -> {
                        Text("1 · Choose your AI Brain", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Try our 60-second offline Demo immediately with zero account or keys, or add a Gemini / Local LAN key in Vault.",
                            color = TextMuted,
                        )
                        Text(if (hasKeys) "✓ AI key detected" else "○ No API key configured yet", color = GlacialCyan)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                onStartDemo()
                                onComplete()
                            }) { Text("Try 60s Offline Demo") }
                            OutlinedButton(onClick = onOpenVault) { Text("Open Vault") }
                        }
                    }
                    1 -> {
                        Text("2 · Connect your Music Source", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "CaveFM supports Spotify Premium (PKCE), Local Folder (SAF MP3/FLAC/OGG), MediaSession (any player), or Offline Demo.",
                            color = TextMuted,
                        )
                        Text(
                            if (spotifyConnected) "✓ Spotify connected" else "○ Spotify optional — Demo & Local Folder work offline",
                            color = GlacialCyan,
                        )
                    }
                    else -> {
                        Text("3 · Build Offline Assets & Go On Air", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Generate starter fallbacks (1 per DJ + station ID first) so the station keeps broadcasting even if Wi-Fi drops.",
                            color = TextMuted,
                        )
                        Button(onClick = onBuildStarterAssets) { Text("Build Starter Pack") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { if (step > 0) step-- }, enabled = step > 0) { Text("Back") }
                Button(onClick = { if (step < 2) step++ else onComplete() }) {
                    Text(if (step < 2) "Next" else "Enter Studio")
                }
            }
        }
    }
}
