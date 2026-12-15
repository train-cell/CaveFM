package com.cavefm.di

import android.content.Context
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.core.SecureStorage
import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BreakEvent
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.StationAlert
import com.cavefm.service.StationCommand
import com.cavefm.service.execute
import com.cavefm.telemetry.DeviceHealthProbe
import com.cavefm.telemetry.TelemetryCollector
import com.cavefm.telemetry.TelemetryPersistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
    val telemetry = TelemetryCollector { if (attempts.trySend(it).isFailure) storage.logger.w("Event buffer full") }
    val deviceProbe = DeviceHealthProbe(context, clock)
    val ai = AiGraph(storage, http, clock, telemetry)
    val radio = RadioGraph(context, storage, ai, http, clock, appScope, telemetry)
    val webhook =
        com.cavefm.telemetry.OutboundHealthWebhook(
            http = http,
            clock = clock,
            redactor = storage.redactor,
            urlProvider = { storage.secureStorage.webhookUrl },
            tokenProvider = { storage.secureStorage.webhookBearerToken },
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
                )
            },
            commandHandler = { action, payload ->
                when (action) {
                    "shoutout" -> {
                        val msg = payload.take(240).trim()
                        if (msg.isNotBlank()) {
                            appScope.launch {
                                radio.shoutoutSource.insert(
                                    com.cavefm.domain.model.ShoutoutItem(
                                        sender = "Couch Remote",
                                        message = msg,
                                        createdAtEpochMs = clock.epochMillis(),
                                    ),
                                )
                            }
                            true
                        } else {
                            false
                        }
                    }
                    "command" -> {
                        val cmd =
                            when (payload) {
                                "FORCE_BREAK" -> StationCommand.FORCE_BREAK
                                "STINGER" -> StationCommand.DROP_STINGER
                                "SKIT" -> StationCommand.SKIT
                                else -> null
                            }
                        if (cmd != null)radio.director.execute(cmd)
                        cmd != null
                    }
                    "dj" -> {
                        val valid = payload.isEmpty() || payload in roster
                        if (valid)radio.director.execute(StationCommand.BROADCASTER, payload.ifEmpty { null })
                        valid
                    }
                    else -> false
                }
            },
        )

    val bridges = LanBridges(context, storage, lanMetricsServer, couchRemoteServer)

    // Preserved delegating accessors for seamless caller compatibility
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

    fun dozeExempt() = context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun recordBluetoothDisconnected() {
        player.blockOutput(true)
        btDisconnectedAlert = true
        refreshActiveAlerts(deviceProbe.health.value)
    }

    fun confirmOutput() {
        btDisconnectedAlert = false
        player.blockOutput(false)
        director.setOutputLost(false)
        appScope.launch { radio.transport.resume() }
        refreshActiveAlerts(deviceProbe.health.value)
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
        syncRedactorSecrets()
        appScope.launch(Dispatchers.IO) { bridges.monitor() }
        appScope.launch { personaRepo.observePersonas().collect { people -> roster = people.filter { it.enabled }.map { it.name } } }
        appScope.launch(Dispatchers.IO) {
            for (row in storage.requests) {
                try {
                    db.ledger().request(row)
                } catch (
                    e: CancellationException,
                ) {
                    throw e
                } catch (_: Exception) {
                    logger.w("Request persistence failed")
                }
            }
        }
        appScope.launch(Dispatchers.IO) {
            for (event in attempts) {
                try {
                    logger.trace(event.breakId, event.status, event.reason)
                    db.ledger().write(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    logger.w("Cannot persist station event")
                }
            }
        }
        appScope.launch {
            director.state.collect { state ->
                priorityGate.setLiveActive(state.phase == DirectorPhase.ON_AIR)
            }
        }
        appScope.launch {
            runCatching { personaRepo.seedDefaultsIfEmpty() }.onFailure { if (it is CancellationException) throw it }
        }
        appScope.launch {
            if (secureStorage.geminiApiKeys().isNotEmpty()) runCatching { verifyGeminiKeys() }
        }
        appScope.launch {
            var lastPersistMs = 0L
            while (true) {
                deviceProbe.poll()
                val health = deviceProbe.health.value
                telemetry.updateDevice(health)
                val metrics = router.metrics()
                telemetry.updateKeyMetrics(metrics)
                ai.persistRouterState()
                if (btDisconnectedAlert && health.btSpeakerName != null) {
                    confirmOutput()
                    director.setOutputLost(false)
                }
                refreshActiveAlerts(health)
                val settings = settingsRepo.settings.value
                if (settings.webhookEnabled) {
                    runCatching { webhook.tick(true, telemetry.snapshot.value, settings, _activeAlerts.value) }
                }
                val now = clock.epochMillis()
                if (now - lastPersistMs >= TELEMETRY_PERSIST_MS) {
                    lastPersistMs = now
                    TelemetryPersistence.persist(db, now, health, telemetry.snapshot.value.totalPregen.p95, metrics)
                }
                delay(DEVICE_POLL_MS)
            }
        }
    }

    private fun refreshActiveAlerts(health: DeviceHealth) {
        val alerts =
            buildList {
                if (health.batteryTempC >= 45.0f) {
                    add(StationAlert.ThermalCritical(health.batteryTempC))
                } else if (deviceProbe.isThermalActive()) {
                    add(StationAlert.ThermalWarning(health.batteryTempC))
                }
                if (deviceProbe.isDiskLowActive()) add(StationAlert.DiskLow(health.diskFreeMb))
                if (btDisconnectedAlert) add(StationAlert.BluetoothDisconnected)
                if (spotifyAuth.reauthRequired.value) add(StationAlert.SpotifyReauthRequired)
                router.alerts.filterIsInstance<GeminiRouter.StationAlertEvent.KeyInvalid>().forEach {
                    add(StationAlert.KeyInvalid(it.keyId))
                }
            }
        _activeAlerts.value = alerts
    }

    companion object {
        const val DEVICE_POLL_MS = 30_000L
        private const val TELEMETRY_PERSIST_MS = 15 * 60 * 1000L
    }
}
