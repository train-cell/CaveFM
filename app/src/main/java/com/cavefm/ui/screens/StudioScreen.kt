package com.cavefm.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.OutputCategory
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.AssetCounts
import com.cavefm.radio.AssetManifestStore
import com.cavefm.radio.ColumnConfig
import com.cavefm.radio.PipelineStepperState
import com.cavefm.radio.WeeklyShow
import com.cavefm.telemetry.ProductionPreview
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.KeyValue
import com.cavefm.ui.components.ScreenHeading
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Broadcaster roster, Program Preview, Weekly Shows, Columns, Voice Profiles & Asset Factory. */
@Composable
fun StudioScreen(
    personas: List<DjPersona>,
    assetCounts: AssetCounts,
    building: Boolean,
    buildProgress: Pair<String, Float>?,
    onBuildMissing: (Int?) -> Unit,
    onCancelBuild: () -> Unit,
    onRegenerate: (PrebuiltScript) -> Unit,
    onPreviewScript: (PrebuiltScript) -> Unit,
    onAudition: (DjPersona) -> Unit,
    onSavePersona: (DjPersona) -> Unit,
    onDeletePersona: (DjPersona) -> Unit,
    auditioning: Boolean = false,
    auditionResult: String?,
    preview: PipelineStepperState = PipelineStepperState(),
    formatClockConfig: FormatClockConfig = FormatClockConfig(),
    pendingShoutouts: List<ShoutoutEntity> = emptyList(),
    activeShoutoutsCount: Int = pendingShoutouts.size,
    onCancelShoutout: (Long) -> Unit = {},
    onRetryShoutout: (Long) -> Unit = {},
    onRescheduleShoutout: ((Long) -> Unit)? = null,
    onCompare: ((DjPersona) -> Unit)? = null,
    onRepair: (() -> Unit)? = null,
    inspections: Map<String, String> = emptyMap(),
    extras: @Composable () -> Unit = {},
    station: StationUiState? = null,
    settings: StationSettings = StationSettings(),
    onRoute: () -> Unit = {},
    guestDedications: List<GuestDedicationEntity> = emptyList(),
    onGuestApprove: (Long, String, Boolean) -> Unit = { _, _, _ -> },
    onGuestReject: (Long) -> Unit = {},
    onUpdateWeeklyShows: ((List<WeeklyShow>) -> Unit)? = null,
    onUpdateColumns: ((List<ColumnConfig>) -> Unit)? = null,
    activeOutputCategory: OutputCategory = OutputCategory.UNKNOWN,
    onUpdateVoiceProfile: ((String, Float?) -> Unit)? = null,
    onUpdateDuckProfile: ((String, Float?) -> Unit)? = null,
    onPreviewVoiceProfile: ((String) -> Unit)? = null,
    onStopVoicePreview: () -> Unit = {},
    computeProductionEstimate: ((Int?, Float?, String) -> ProductionPreview.Estimate)? = null,
    onUpdateCost: (Float?, String) -> Unit = { _, _ -> },
    starterPreviewNonce: Long = 0L,
) {
    var editing by remember { mutableStateOf<DjPersona?>(null) }
    var creating by remember { mutableStateOf(false) }
    var showAssets by remember { mutableStateOf(false) }
    var showPreviewModal by remember { mutableStateOf(false) }

    LaunchedEffect(starterPreviewNonce) {
        if (starterPreviewNonce > 0L) showPreviewModal = true
    }

    if (showPreviewModal && computeProductionEstimate != null) {
        ProductionPreviewDialog(
            settings = settings,
            computeEstimate = computeProductionEstimate,
            onUpdateCost = onUpdateCost,
            onDismiss = { showPreviewModal = false },
            onConfirmBuild = { cap -> onBuildMissing(cap) },
        )
    }
    if (creating || editing != null) {
        BroadcasterEditorDialog(
            initial = editing,
            personas = personas,
            onAudition = onAudition,
            auditioning = auditioning,
            auditionResult = auditionResult,
            preview = preview,
            onCompare = onCompare,
            onDismiss = {
                creating = false
                editing = null
            },
            onSave = { persona ->
                onSavePersona(persona)
                creating = false
                editing = null
            },
            onDelete = { persona ->
                onDeletePersona(persona)
                editing = null
            },
        )
    }

    val now = stationTime(settings.timezone)
    LazyColumn(
        modifier = Modifier.fillMaxSize().stationSurface().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ScreenHeading(
                        stationCopy("Στούντιο", "Studio"),
                        stationCopy("Εκφωνητές, πρόγραμμα & παραγωγή", "Broadcasters & pre-rendered assets"),
                    )
                }
                Button(onClick = { creating = true }) { Text(stationCopy("+ Νέος DJ", "+ New DJ")) }
            }
        }
        item {
            if (station == null) {
                ShiftStrip(personas)
            } else {
                ProgramPreview(
                    station,
                    settings,
                    now.format(DateTimeFormatter.ofPattern("HH:mm  z", Locale.ENGLISH)),
                    now.hour,
                    personas,
                    pendingShoutouts,
                    assetCounts.fallbacks,
                    station.currentTrack?.let { rememberInterpolatedProgressMs(it) } ?: 0L,
                    { editing = it },
                    onRoute,
                    activeCount = activeShoutoutsCount,
                )
            }
        }
        item { extras() }
        if (onUpdateWeeklyShows != null) {
            item { WeeklyShowsCard(settings.weeklyShows, personas, settings.timezone, onUpdateWeeklyShows) }
        }
        if (onUpdateColumns != null) {
            item { RadioColumnsCard(settings.columnConfigs, settings.weeklyShows, onUpdateColumns) }
        }
        if (onUpdateVoiceProfile != null && onPreviewVoiceProfile != null) {
            item {
                VoiceProfilesCard(
                    settings,
                    activeOutputCategory,
                    onUpdateVoiceProfile,
                    onUpdateDuckProfile ?: { _, _ -> },
                    onPreviewVoiceProfile,
                    onStopVoicePreview,
                )
            }
        }
        item { HourRehearsalCard(personas, formatClockConfig, activeShoutoutsCount, now.hour, settings.columnConfigs) }
        if (pendingShoutouts.isNotEmpty()) {
            item {
                ShoutoutInboxCard(
                    pendingShoutouts,
                    onCancelShoutout,
                    onRetryShoutout,
                    station,
                    onRescheduleShoutout,
                    activeShoutoutsCount,
                )
            }
        }
        if (guestDedications.any { it.status == "pending" }) {
            item { GuestInboxCard(guestDedications, onGuestApprove, onGuestReject) }
        }
        item {
            CaveCard {
                Text("ASSET FACTORY", style = MaterialTheme.typography.labelLarge, color = TextMuted)
                KeyValue("SFX", "${assetCounts.sfx}/3")
                KeyValue("Stingers", "${assetCounts.stingers}/15")
                KeyValue("Parody Skits", "${assetCounts.skits}/10")
                KeyValue("Fallbacks", "${assetCounts.fallbacks}/10")
                if (inspections.isNotEmpty()) {
                    Text(
                        inspections.values.groupingBy { it }.eachCount().entries.joinToString(
                            " · ",
                        ) { "${it.value} ${it.key.lowercase()}" },
                        color = TextMuted,
                    )
                    if (onRepair != null && inspections.values.any { it != "VALID" }) {
                        TextButton(onClick = onRepair, enabled = !building) { Text("Rebuild unhealthy clips") }
                    }
                }
                if (building && buildProgress != null) {
                    LinearProgressIndicator(progress = { buildProgress.second }, modifier = Modifier.fillMaxWidth())
                }
                buildProgress?.let { Text(it.first, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextMuted) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { if (computeProductionEstimate != null) showPreviewModal = true else onBuildMissing(null) },
                        enabled = !building,
                    ) { Text("Build Missing") }
                    if (building) {
                        TextButton(onClick = onCancelBuild) { Text("Cancel") }
                    } else {
                        TextButton(onClick = { showAssets = !showAssets }) {
                            Text(if (showAssets) "Hide Assets" else "Browse Assets")
                        }
                    }
                }
            }
        }
        if (showAssets) {
            val scripts = DefaultStationBible.stingers + DefaultStationBible.parodySkits + DefaultStationBible.offlineFallbacks
            items(scripts, key = { "${it.segmentType}_${it.id}" }) { script ->
                CaveCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                script.title,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            inspections[AssetManifestStore.keyOf(script)]?.let { Text(it, color = GlacialCyan) }
                            Text(script.text, fontSize = 12.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onPreviewScript(script) }) { Text("Play") }
                        TextButton(onClick = { onRegenerate(script) }) { Text("Regen") }
                    }
                }
            }
        }
        if (auditioning || auditionResult != null) {
            item { PipelineStepperCard(preview) }
            item {
                CaveCard {
                    if (auditioning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    auditionResult?.let { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = GlacialCyan) }
                }
            }
        }
        items(personas, key = { it.id }) { persona ->
            PersonaCard(persona, auditioning, onAudition, onEdit = { editing = persona })
        }
    }
}
