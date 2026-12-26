package com.cavefm.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.domain.model.StationSettings
import com.cavefm.telemetry.ProductionPreview
import com.cavefm.ui.components.CaveChip

/**
 * NEW-19 & FIX-01: Zero-call Production Preview modal shared by Onboarding Starter Pack
 * and Studio Asset Factory. Never makes any network call until user taps Build.
 */
@Composable
internal fun ProductionPreviewDialog(
    settings: StationSettings,
    computeEstimate: (maxClips: Int?, costPerCall: Float?, unit: String) -> ProductionPreview.Estimate,
    onUpdateCost: (Float?, String) -> Unit,
    onDismiss: () -> Unit,
    onConfirmBuild: (maxClips: Int?) -> Unit,
) {
    val greek = LocalConfiguration.current.locales[0].language == "el"
    var cap by remember { mutableStateOf<Int?>(null) }
    var showCostInputs by remember { mutableStateOf(settings.costPerCall != null) }
    var unitPriceText by remember { mutableStateOf(settings.costPerCall?.toString().orEmpty()) }
    var currency by remember { mutableStateOf(settings.costUnit.ifBlank { "€" }) }

    val parsedPrice =
        unitPriceText
            .trim()
            .replace(',', '.')
            .toFloatOrNull()
            ?.takeIf { it > 0f }
    val estimate = remember(cap, parsedPrice, currency) { computeEstimate(cap, parsedPrice, currency) }
    val summary = remember(estimate, greek) { ProductionPreview.render(estimate, greek = greek) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stationCopy("Προεπισκόπηση παραγωγής (0 κλήσεις)", "Production preview (zero calls)")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaveChip(stationCopy("Starter (5)", "Starter (5)"), cap == 5) { cap = 5 }
                    CaveChip(stationCopy("Μικρό (12)", "Compact (12)"), cap == 12) { cap = 12 }
                    CaveChip(stationCopy("Όλα", "All missing"), cap == null) { cap = null }
                }
                Text(summary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                CaveChip(
                    stationCopy("Ορισμός τιμής ανά κλήση", "Set optional unit cost"),
                    showCostInputs,
                ) { showCostInputs = !showCostInputs }
                if (showCostInputs) {
                    OutlinedTextField(
                        value = unitPriceText,
                        onValueChange = {
                            unitPriceText = it.take(10)
                            onUpdateCost(it.trim().replace(',', '.').toFloatOrNull(), currency)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stationCopy("Τιμή/κλήση (προαιρετικό)", "Unit price (optional)")) },
                    )
                    OutlinedTextField(
                        value = currency,
                        onValueChange = {
                            currency = it.take(4).ifBlank { "€" }
                            onUpdateCost(parsedPrice, currency)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stationCopy("Μονάδα", "Unit")) },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stationCopy("Ακύρωση", "Cancel")) }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onConfirmBuild(cap)
                },
                enabled = estimate.newTexts > 0,
            ) { Text(stationCopy("Έναρξη παραγωγής", "Build now")) }
        },
    )
}
