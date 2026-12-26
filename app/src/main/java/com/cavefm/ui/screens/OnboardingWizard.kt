package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cavefm.R
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.AbyssVoid
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.TextMuted

/**
 * Guided 3-step First-Run Onboarding Wizard (FIX-01, FIX-04, FIX-05, FIX-18, NEW-19).
 * Lives as a real NavHost destination, scrolls cleanly at 2x font scale on 320dp,
 * exposes real Demo / Local Folder picker / Spotify / Other controls, and routes
 * Build Starter Pack to Studio with a zero-call preview before any generation begins.
 */
@Composable
fun OnboardingWizard(
    hasKeys: Boolean,
    spotifyConnected: Boolean,
    onStartDemo: () -> Unit,
    onOpenVault: () -> Unit,
    onBuildStarterAssets: () -> Unit,
    onComplete: () -> Unit,
    onPickFolder: () -> Unit = {},
    onConnectSpotify: () -> Unit = {},
    onOtherSources: () -> Unit = {},
    onEnterStudio: () -> Unit = onComplete,
    folderStatus: String? = null,
    starterPreview: () -> String = { "" },
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var actionLocked by remember { mutableStateOf(false) }

    fun singleTap(action: () -> Unit) {
        if (actionLocked) return
        actionLocked = true
        action()
    }

    Surface(color = AbyssVoid, modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    stringResource(R.string.wizard_step, step + 1),
                    style = MaterialTheme.typography.labelLarge,
                    color = GlacialCyan,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { singleTap(onComplete) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.wizard_skip)) }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CaveCard {
                    when (step) {
                        0 -> {
                            Text(
                                stationCopy("1 · Άκου αμέσως ή βάλε κλειδί AI", "1 · Choose your AI Brain"),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                stationCopy(
                                    "Άκου το 60″ offline demo με ένα πάτημα χωρίς λογαριασμό ή κλειδιά, ή πρόσθεσε Gemini / Local LAN στο Vault.",
                                    "Try our 60-second offline Demo immediately with zero account or keys, or add a Gemini / Local LAN key in Vault.",
                                ),
                                color = TextMuted,
                            )
                            Text(
                                if (hasKeys) {
                                    stationCopy("✓ Βρέθηκε κλειδί AI", "✓ AI key detected")
                                } else {
                                    stationCopy("○ Δεν έχει ρυθμιστεί κλειδί AI ακόμη", "○ No API key configured yet")
                                },
                                color = GlacialCyan,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        singleTap {
                                            onStartDemo()
                                            onComplete()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_try_demo)) }
                                OutlinedButton(
                                    onClick = { singleTap(onOpenVault) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_open_vault)) }
                            }
                        }
                        1 -> {
                            Text(
                                stationCopy("2 · Διάλεξε πηγή μουσικής", "2 · Connect your Music Source"),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                stationCopy(
                                    "Ξεκίνα με το offline demo, επίλεξε τοπικό φάκελο μουσικής (MP3/FLAC/OGG/WAV) ή σύνδεσε Spotify.",
                                    "Start with the offline demo, pick a local audio folder (SAF MP3/FLAC/OGG/WAV), or connect Spotify.",
                                ),
                                color = TextMuted,
                            )
                            Text(
                                if (spotifyConnected) {
                                    stationCopy("✓ Spotify συνδεδεμένο", "✓ Spotify connected")
                                } else {
                                    stationCopy(
                                        "○ Το Spotify είναι προαιρετικό — Demo & φάκελος παίζουν offline",
                                        "○ Spotify optional — Demo & Local Folder work offline",
                                    )
                                },
                                color = GlacialCyan,
                            )
                            folderStatus?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = MonitoringEmerald)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onPickFolder,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_pick_folder)) }
                                OutlinedButton(
                                    onClick = {
                                        singleTap {
                                            onStartDemo()
                                            onComplete()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_try_demo)) }
                                OutlinedButton(
                                    onClick = { singleTap(onConnectSpotify) },
                                    enabled = !spotifyConnected,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        if (spotifyConnected) {
                                            stationCopy("Spotify συνδεδεμένο", "Spotify connected")
                                        } else {
                                            stringResource(R.string.wizard_connect_spotify)
                                        },
                                    )
                                }
                                TextButton(
                                    onClick = { singleTap(onOtherSources) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_other_sources)) }
                                TextButton(
                                    onClick = { singleTap(onComplete) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.wizard_later)) }
                            }
                        }
                        else -> {
                            Text(
                                stationCopy("3 · Τοπικά εφεδρικά clips & Στούντιο", "3 · Build Offline Assets & Go On Air"),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                stationCopy(
                                    "Δες προεπισκόπηση κόστους και διαθέσιμου παρόχου στο Στούντιο πριν ξεκινήσει οποιαδήποτε κλήση.",
                                    "Preview reusable clips, calls, and available provider in Studio before starting any generation.",
                                ),
                                color = TextMuted,
                            )
                            val previewText = remember(step) { starterPreview() }
                            if (previewText.isNotBlank()) {
                                Text(previewText, style = MaterialTheme.typography.bodySmall, color = GlacialCyan)
                            }
                            Button(
                                onClick = { singleTap(onBuildStarterAssets) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.wizard_build_pack)) }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { if (step > 0) step-- },
                    enabled = step > 0,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.wizard_back)) }
                Button(
                    onClick = { if (step < 2) step++ else singleTap(onEnterStudio) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(if (step < 2) R.string.wizard_next else R.string.wizard_enter_studio))
                }
            }
        }
    }
}
