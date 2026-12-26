package com.cavefm.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.telemetry.ProductionPreview
import com.cavefm.ui.screens.ListenerFeedbackCard
import com.cavefm.ui.screens.OfflineRehearsalCard
import com.cavefm.ui.screens.ProductionTools
import com.cavefm.ui.screens.StudioScreen
import com.cavefm.ui.viewmodel.StationUiState
import com.cavefm.ui.viewmodel.StudioUiState
import com.cavefm.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.pow

@Composable
internal fun StudioTabPanel(
    container: AppContainer,
    stationState: StationUiState,
    studioState: StudioUiState,
    studioVm: StudioViewModel,
    settings: StationSettings,
    personas: List<DjPersona>,
    pendingShoutouts: List<ShoutoutEntity>,
    activeShoutouts: List<ShoutoutEntity>,
    guestDedications: List<GuestDedicationEntity>,
    starterPreviewNonce: Long,
    hasKeys: Boolean,
    onRouteOnAir: () -> Unit,
) {
    val context = LocalContext.current
    val greek =
        androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            .language == "el"
    val scope = rememberCoroutineScope()
    val telemetry by container.telemetry.snapshot.collectAsStateWithLifecycle()

    StudioScreen(
        personas = personas,
        assetCounts = studioState.assetCounts,
        building = studioState.building,
        buildProgress = studioState.buildProgress,
        onBuildMissing = { maxClips -> studioVm.buildMissing(maxClips) },
        onCancelBuild = studioVm::cancelBuild,
        onRegenerate = studioVm::regenerate,
        onPreviewScript = { studioVm.previewScript(context.filesDir, it) },
        onAudition = { studioVm.audition(it, settings) },
        onSavePersona = studioVm::savePersona,
        onDeletePersona = studioVm::deletePersona,
        auditioning = studioState.auditioning,
        auditionResult = studioState.auditionResult,
        preview = studioState.pipeline,
        formatClockConfig = settings.formatClock,
        pendingShoutouts = pendingShoutouts,
        activeShoutoutsCount = activeShoutouts.size,
        onCancelShoutout = { id ->
            scope.launch {
                container.db.shoutoutDao().delete(id)
                container.director.wake()
            }
        },
        onRetryShoutout = { id ->
            scope.launch {
                container.db.shoutoutDao().clearFailure(id)
                container.director.wake()
            }
        },
        onRescheduleShoutout = { id ->
            scope.launch {
                val now = container.clock.epochMillis()
                container.db.shoutoutDao().delete(id)
                pendingShoutouts.firstOrNull { it.id == id }?.let { old ->
                    container.db.shoutoutDao().insert(
                        old.copy(
                            id = 0,
                            consumed = false,
                            failure = null,
                            windowStartMs = now,
                            windowEndMs = now + 15 * 60_000L,
                            expiresMs = null,
                        ),
                    )
                }
                container.director.wake()
            }
        },
        onCompare = studioVm::compare,
        onRepair = studioVm::repair,
        inspections = studioState.inspections,
        extras = {
            ProductionTools(container, settings, personas)
            ListenerFeedbackCard(container, container.storage.listenerFeedback)
            OfflineRehearsalCard(container, settings, container.settingsRepo::update)
        },
        station = stationState,
        settings = settings,
        onRoute = onRouteOnAir,
        guestDedications = guestDedications,
        // NEW-15: Atomic Room transaction + BOTH sender & host consent + expiry check.
        onGuestApprove = { id, editedMessage, hostAllowsAi ->
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val now = container.clock.epochMillis()
                    var approved = false
                    container.db.withTransaction {
                        val g = container.db.guestDedicationDao().getById(id) ?: return@withTransaction
                        val effectiveAi = g.allowAiProvider && hostAllowsAi
                        val msg = editedMessage.ifBlank { g.message }
                        val claimed = container.db.guestDedicationDao().claimPending(id, msg, effectiveAi, now)
                        if (claimed > 0) {
                            val sid =
                                container.db.shoutoutDao().insert(
                                    ShoutoutEntity(
                                        sender = g.sender.ifBlank { "Επισκέπτης" },
                                        message = msg,
                                        requestedTrackUri = null,
                                        createdAtEpochMs = now,
                                        allowAiProvider = effectiveAi,
                                        requestId = g.requestId.ifBlank { null },
                                    ),
                                )
                            container.db.guestDedicationDao().attachShoutout(id, sid)
                            approved = true
                        }
                    }
                    if (approved) container.director.wake()
                }
            }
        },
        onGuestReject = { id ->
            scope.launch(Dispatchers.IO) { container.db.guestDedicationDao().setStatus(id, "rejected") }
        },
        onUpdateWeeklyShows = { shows -> container.settingsRepo.update { it.copy(weeklyShows = shows) } },
        onUpdateColumns = { cols -> container.settingsRepo.update { it.copy(columnConfigs = cols) } },
        activeOutputCategory = telemetry.device.outputCategory,
        onUpdateVoiceProfile = { cat, db ->
            val key = cat.lowercase()
            container.settingsRepo.update { s ->
                val map = s.voiceProfiles.toMutableMap()
                map.remove(cat.uppercase())
                if (db == null) map.remove(key) else map[key] = db.coerceIn(-6f, 6f)
                s.copy(voiceProfiles = map)
            }
        },
        onUpdateDuckProfile = { cat, db ->
            val key = cat.lowercase()
            container.settingsRepo.update { s ->
                val map = s.duckProfiles.toMutableMap()
                map.remove(cat.uppercase())
                if (db == null) map.remove(key) else map[key] = db.coerceIn(-12f, 12f)
                s.copy(duckProfiles = map)
            }
        },
        onPreviewVoiceProfile = { cat ->
            scope.launch(Dispatchers.Default) {
                val key = cat.lowercase()
                val gainDb = settings.voiceProfiles[key] ?: settings.voiceProfiles[cat.uppercase()] ?: 0f
                val lin = 10.0.pow(gainDb.toDouble() / 20.0).toFloat()
                val (raw, rate) =
                    runCatching {
                        context.assets.open("demo/echo.wav").use {
                            val wav = WavCodec.decode(it.readBytes())
                            FloatArray(wav.samples.size) { i -> wav.samples[i] / 32768f } to wav.sampleRate
                        }
                    }.getOrElse { container.radio.demoSource.generateSynthLoop(1.2f) to 24_000 }
                val scaled = FloatArray(raw.size) { i -> raw[i] * lin }
                val limited = DynamicsProcessor.limit(scaled, ceilingDb = -1.5)
                container.priorityGate.playPreview(limited, rate)
            }
        },
        onStopVoicePreview = { container.player.stopActive() },
        computeProductionEstimate = { maxClips, unitPrice, unit ->
            val effective = settings.copy(costPerCall = unitPrice, costUnit = unit)
            ProductionPreview.fromLocalState(
                factory = container.assetFactory,
                budget = container.storage.synthesisBudget.snapshot(),
                settings = effective,
                hasCloudKeys = hasKeys,
                maxClips = maxClips,
                greek = greek,
            )
        },
        onUpdateCost = { price, unit ->
            container.settingsRepo.update { it.copy(costPerCall = price, costUnit = unit) }
        },
        starterPreviewNonce = starterPreviewNonce,
    )
}
