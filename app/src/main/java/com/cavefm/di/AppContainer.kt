package com.cavefm.di

import android.content.Context
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.core.SecureStorage
import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.BreakEvent
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.StationAlert
import com.cavefm.telemetry.DeviceHealthProbe
import com.cavefm.telemetry.SourceReadiness
import com.cavefm.telemetry.StationReadiness
import com.cavefm.telemetry.TelemetryCollector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Thin manual DI root (no Hilt) composing [StorageGraph], [AiGraph], and [RadioGraph].
 * One instance per process, owned by [com.cavefm.CaveFmApp].
 */
class AppContainer(
    private val context: Context,
    secureStorage: SecureStorage = SecureStorage.fromContext(context),
) {
    val appScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Default +
                kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
                    if (err !is CancellationException) runCatching { storage.logger.w("Background scope error: ${err.message}") }
                },
        )
    val clock: TimeProvider = SystemTimeProvider()
    val http: OkHttpClient =
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

    val storage = StorageGraph(context, clock, secureStorage)
    val packs = com.cavefm.features.PackInstaller(storage)
    private val attempts = Channel<BreakEvent>(256)
    private val decisions = Channel<BreakDecisionEntity>(128)
    private var telemetryRef: TelemetryCollector? = null
    val telemetry =
        TelemetryCollector(
            onEvent = { ev ->
                val t = telemetryRef
                if (t != null) {
                    EventPersistence.enqueueEvent(appScope, attempts, storage.db, storage.logger, t, clock, ev)
                } else {
                    attempts.trySend(ev)
                }
            },
            onDecision = { dec ->
                if (decisions.trySend(dec).isFailure) telemetryRef?.recordQueueDrop("decisions")
            },
        )
    val deviceProbe = DeviceHealthProbe(context, clock)
    val ai =
        AiGraph(storage, http, clock, telemetry) {
            AlertsWiring.bedDuckDb(storage.settingsRepo.settings.value, deviceProbe.health.value.outputCategory)
        }
    val radio =
        RadioGraph(
            context,
            storage,
            ai,
            http,
            clock,
            appScope,
            telemetry,
            voiceGainFor = {
                AlertsWiring.voiceGainLinear(storage.settingsRepo.settings.value, deviceProbe.health.value.outputCategory)
            },
        )

    fun currentReadiness(): StationReadiness {
        val st = radio.director.state.value
        val s = storage.settingsRepo.settings.value
        return SourceReadiness.evaluate(
            phase = st.phase,
            sourceType = radio.musicSource.type,
            problem = radio.transport.problemState.value,
            currentTrackPlaying = st.currentTrack?.isPlaying == true,
            outputLost = st.outputLost,
            lastSuccessEpochMs = radio.transport.lastSuccess(),
            nowMs = clock.epochMillis(),
            spotifyConnected = radio.spotifyAuth.connected.value,
            spotifyReauthRequired = radio.spotifyAuth.reauthRequired.value,
            localFolderReady = radio.localFolderSource.treeUri().isNotBlank() && !radio.localFolderSource.permissionRevoked,
            mediaSessionPermitted = radio.mediaSessionSensor.isActive,
            icyUrlValid = s.icyStreamUrl.trim().startsWith("https://"),
        )
    }

    val webhook =
        com.cavefm.telemetry.OutboundHealthWebhook(
            http = http,
            clock = clock,
            redactor = storage.redactor,
            urlProvider = { storage.secureStorage.webhookUrl },
            tokenProvider = { storage.secureStorage.webhookBearerToken },
            readinessProvider = ::currentReadiness,
        )
    val lanMetricsServer =
        com.cavefm.telemetry.LanMetricsServer(
            tokenProvider = { storage.secureStorage.lanMetricsToken },
            metricsProvider = {
                com.cavefm.telemetry.DiagnosticsExporter
                    .prometheusText(telemetry.snapshot.value, storage.redactor)
            },
            healthProvider = {
                com.cavefm.telemetry.DiagnosticsExporter.redactedJson(
                    telemetry.snapshot.value,
                    storage.settingsRepo.settings.value,
                    storage.redactor,
                    currentReadiness(),
                    _activeAlerts.value,
                    timestampMs = clock.epochMillis(),
                )
            },
        )

    @Volatile private var roster = listOf<String>()
    val couchRemoteServer =
        com.cavefm.remote.CouchRemoteServer(
            clock = clock,
            nowPlayingProvider = {
                val st = radio.director.state.value
                com.cavefm.remote.RemoteStatusSnapshot(
                    trackTitle = st.currentTrack?.name ?: "Standby",
                    trackArtist = st.currentTrack?.artist.orEmpty(),
                    activeDj = st.activePersona?.name ?: settingsRepo.settings.value.stationName,
                    albumArtUrl = st.currentTrack?.albumArtUrl,
                    mode = st.phase.name,
                    djs = roster,
                    guestEnabled = settingsRepo.settings.value.guestDedicationsEnabled,
                )
            },
            commandHandler = RemoteWiring.commandHandler(radio, storage, db, clock) { roster },
            shoutoutStatusProvider = { id -> RemoteWiring.shoutoutStatus(radio, db, clock, id) },
            guestSubmitHandler = RemoteWiring.guestSubmitHandler(db, clock) { settingsRepo.settings.value.guestDedicationsEnabled },
            guestStatusProvider = { tok -> RemoteWiring.guestStatusJson(db, radio, clock, tok) },
            onGuestRevoked = { tok -> appScope.launch(Dispatchers.IO) { runCatching { db.guestDedicationDao().revokeForToken(tok) } } },
        )

    val bridges = LanBridges(context, storage, lanMetricsServer, couchRemoteServer)

    val secureStorage get() = storage.secureStorage
    val redactor get() = storage.redactor
    val logger get() = storage.logger
    val settingsRepo get() = storage.settingsRepo
    val db get() = storage.db
    val personaRepo get() = storage.personaRepo
    val router get() = ai.router
    val scriptGenerator get() = ai.scriptGenerator
    val ttsClient get() = ai.ttsClient
    val keyVerifier get() = ai.keyVerifier
    val breakFactory get() = ai.breakFactory
    val assetFactory get() = ai.assetFactory
    val spotifyAuth get() = radio.spotifyAuth
    val spotifyApi get() = radio.spotifyApi
    val contextEngine get() = radio.contextEngine
    val shoutoutSource get() = radio.shoutoutSource
    val player get() = radio.player
    val priorityGate get() = radio.priorityGate
    val director get() = radio.director

    private var btDisconnectedAlert = false
    private val _activeAlerts = MutableStateFlow<List<StationAlert>>(emptyList())
    val activeAlerts: StateFlow<List<StationAlert>> = _activeAlerts.asStateFlow()

    @Volatile private var autoResumeEligible = false

    fun dozeExempt() = context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun recordBluetoothDisconnected() {
        player.blockOutput(true)
        btDisconnectedAlert = true
        // FIX-15: Auto-resume ONLY when the same session was actively playing (never if user paused!).
        autoResumeEligible =
            radio.director.state.value.currentTrack
                ?.isPlaying == true &&
            !radio.transport.isUserPaused
        AlertsWiring.refresh(deviceProbe.health.value, btDisconnectedAlert, deviceProbe, spotifyAuth, router, _activeAlerts)
    }

    fun clearOutputResume() {
        autoResumeEligible = false
    }

    fun confirmOutput() = confirmOutput(auto = false)

    private fun confirmOutput(auto: Boolean) {
        val shouldResumeMusic = !auto || autoResumeEligible
        btDisconnectedAlert = false
        autoResumeEligible = false
        player.blockOutput(false)
        director.setOutputLost(false)
        if (shouldResumeMusic) {
            appScope.launch { radio.transport.resumeAfterOutputRestored(auto = auto) }
        }
        AlertsWiring.refresh(deviceProbe.health.value, btDisconnectedAlert, deviceProbe, spotifyAuth, router, _activeAlerts)
    }

    fun syncRedactorSecrets() = storage.syncRedactorSecrets()

    fun refreshKeys() = ai.refreshKeys()

    suspend fun verifyGeminiKeys(): List<KeyVerifyResult> = ai.verifyGeminiKeys()

    fun close() {
        lanMetricsServer.stop()
        couchRemoteServer.stop()
        appScope.cancel()
        runCatching { db.close() }
    }

    init {
        telemetryRef = telemetry
        syncRedactorSecrets()
        appScope.launch(Dispatchers.IO) { bridges.monitor() }
        appScope.launch { personaRepo.observePersonas().collect { people -> roster = people.filter { it.enabled }.map { it.name } } }
        // FIX-02 & NEW-16: React immediately to privacy revocation and strict offline activation.
        appScope.launch {
            var prevAllow = settingsRepo.settings.value.allowSourceMetadataToAi
            var prevOffline = settingsRepo.settings.value.offlineStrict
            settingsRepo.settings.collect { s ->
                if (prevAllow && !s.allowSourceMetadataToAi) director.onPrivacyRevoked()
                if (!prevOffline && s.offlineStrict) {
                    director.cancelForOffline()
                    radio.transport.stopIfNetworkSource()
                    lanMetricsServer.stop()
                    couchRemoteServer.stop()
                }
                prevAllow = s.allowSourceMetadataToAi
                prevOffline = s.offlineStrict
            }
        }
        appScope.launch(Dispatchers.IO) {
            for (row in storage.requests) {
                try {
                    db.ledger().request(row)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    logger.w("Request persistence failed")
                    telemetry.recordQueueDrop("requests_write")
                }
            }
        }
        EventPersistence.start(appScope, attempts, decisions, db, logger, telemetry, clock)
        appScope.launch {
            director.state.collect { state -> priorityGate.setLiveActive(state.phase == DirectorPhase.ON_AIR) }
        }
        appScope.launch {
            runCatching { personaRepo.seedDefaultsIfEmpty() }.onFailure { if (it is CancellationException) throw it }
        }
        appScope.launch {
            if (!settingsRepo.settings.value.offlineStrict && secureStorage.geminiApiKeys().isNotEmpty()) {
                runCatching { verifyGeminiKeys() }
            }
        }
        AppPollLoop.start(
            container = this,
            isBtAlert = { btDisconnectedAlert },
            onAutoConfirmOutput = { confirmOutput(auto = true) },
            onRefreshAlerts = {
                AlertsWiring.refresh(deviceProbe.health.value, btDisconnectedAlert, deviceProbe, spotifyAuth, router, _activeAlerts)
            },
        )
    }

    companion object {
        const val DEVICE_POLL_MS = 30_000L
    }
}
