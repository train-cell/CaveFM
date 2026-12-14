package com.cavefm.di

import android.content.Context
import androidx.room.Room
import com.cavefm.audio.playback.AndroidAudioPlayer
import com.cavefm.audio.playback.MusicControl
import com.cavefm.brain.GeminiKeyVerifier
import com.cavefm.brain.GeminiLlmClient
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.KeySlot
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.brain.PromptBuilder
import com.cavefm.brain.ScriptGenerator
import com.cavefm.core.RedactedLogger
import com.cavefm.core.SecretRedactor
import com.cavefm.core.SecureStorage
import com.cavefm.core.SharedPreferencesStore
import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.data.repo.PersonaRepository
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.StationAlert
import com.cavefm.music.SpotifyApiClient
import com.cavefm.music.SpotifyAuthManager
import com.cavefm.radio.AssetFactory
import com.cavefm.radio.AssetFallbackSource
import com.cavefm.radio.ContextEngine
import com.cavefm.radio.LiveBreakFactory
import com.cavefm.radio.MusicSource
import com.cavefm.radio.PersonaSource
import com.cavefm.radio.RadioDirector
import com.cavefm.radio.ShoutoutSource
import com.cavefm.telemetry.DeviceHealthProbe
import com.cavefm.telemetry.TelemetryCollector
import com.cavefm.telemetry.TelemetryPersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual dependency graph (no Hilt). One instance per process, owned by
 * [com.cavefm.CaveFmApp]; the foreground service and all screens share it.
 */
class AppContainer(
    private val context: Context,
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val clock: TimeProvider = SystemTimeProvider()
    val http: OkHttpClient =
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

    val secureStorage: SecureStorage = SecureStorage.fromContext(context)
    val redactor = SecretRedactor()
    val logger = RedactedLogger(redactor, logFile = File(context.filesDir, "logs/cavefm.log"))
    val settingsRepo: SettingsRepository =
        SettingsRepository(
            SharedPreferencesStore(
                context.getSharedPreferences("cavefm_settings", Context.MODE_PRIVATE),
            ),
        )
    val db: CaveFmDatabase =
        Room
            .databaseBuilder(context, CaveFmDatabase::class.java, CaveFmDatabase.NAME)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    val personaRepo = PersonaRepository(db.personaDao())

    private val breaksCacheDir = File(context.cacheDir, "breaks")
    private val assetsRoot = File(context.filesDir, "assets")
    private var btDisconnectedAlert = false

    private fun keySlots(): List<KeySlot> = secureStorage.geminiApiKeys().mapIndexed { i, key -> KeySlot("key_$i", key) }

    var router: GeminiRouter =
        GeminiRouter(keySlots(), settingsRepo.settings.value.llmModels, settingsRepo.settings.value.ttsModels, clock)
        private set
    private val prompts = PromptBuilder()
    var scriptGenerator: ScriptGenerator = ScriptGenerator(GeminiLlmClient(http), router, prompts, clock, logger)
        private set
    val ttsClient = GeminiTtsClient(http)
    val keyVerifier = GeminiKeyVerifier(http)
    val telemetry = TelemetryCollector()
    val deviceProbe = DeviceHealthProbe(context, clock)
    val breakFactory = LiveBreakFactory(scriptGenerator, router, ttsClient, breaksCacheDir, clock, telemetry, assetsRoot, logger)

    private val _activeAlerts = MutableStateFlow<List<StationAlert>>(emptyList())
    val activeAlerts: StateFlow<List<StationAlert>> = _activeAlerts.asStateFlow()

    fun recordBluetoothDisconnected() {
        btDisconnectedAlert = true
        refreshActiveAlerts(deviceProbe.health.value)
    }

    /** Syncs every stored secret into [redactor] so logs/exports never leak them. */
    fun syncRedactorSecrets() {
        secureStorage.allSecrets().forEach { redactor.register(it) }
    }

    /** Rebuilds router + script generator after BYOK keys or model cascades change. */
    fun refreshKeys() {
        syncRedactorSecrets()
        router =
            GeminiRouter(
                keySlots(),
                settingsRepo.settings.value.llmModels,
                settingsRepo.settings.value.ttsModels,
                clock,
            )
        scriptGenerator = ScriptGenerator(GeminiLlmClient(http), router, prompts, clock, logger)
        breakFactory.refresh(scriptGenerator, router)
        telemetry.updateKeyMetrics(router.metrics())
    }

    suspend fun verifyGeminiKeys(): List<KeyVerifyResult> {
        val s = settingsRepo.settings.value
        val configured = (s.llmModels + s.ttsModels).distinct()
        val results = keyVerifier.verifyKeys(keySlots(), configured)
        val live = results.firstOrNull { it.ok }?.availableModels.orEmpty()
        if (live.isNotEmpty()) {
            val llm = GeminiKeyVerifier.discoverFreeLlmModels(live, s.llmModels)
            val tts = GeminiKeyVerifier.discoverTtsModels(live, s.ttsModels)
            if (llm.isNotEmpty() || tts.isNotEmpty()) {
                settingsRepo.update { cur ->
                    cur.copy(
                        llmModels = llm.ifEmpty { cur.llmModels },
                        ttsModels = tts.ifEmpty { cur.ttsModels },
                    )
                }
                refreshKeys()
            }
            logger.i("Verified ${results.size} key(s); live free LLM=${llm.joinToString()} | TTS=${tts.joinToString()}")
        }
        return results
    }

    val spotifyAuth = SpotifyAuthManager(http, secureStorage, clock)
    val spotifyApi = SpotifyApiClient(http, spotifyAuth, clock = clock, logger = logger)
    private val musicSource =
        object : MusicSource {
            override suspend fun state() = spotifyApi.state()

            override suspend fun nextInQueue() = spotifyApi.nextInQueue()

            override suspend fun playContext(uri: String?) = spotifyApi.play(uri)
        }
    private val musicControl =
        object : MusicControl {
            override suspend fun pause() {
                spotifyApi.pause()
            }

            override suspend fun resume() {
                spotifyApi.play(null)
            }
        }

    val contextEngine = ContextEngine(http, settingsRepo, db.usedHeadlineDao(), clock)

    val shoutoutSource =
        object : ShoutoutSource {
            override suspend fun pending() =
                db
                    .shoutoutDao()
                    .observePending()
                    .first()
                    .map { it.toItem() }

            override suspend fun insert(item: ShoutoutItem) {
                db.shoutoutDao().insert(
                    ShoutoutEntity(
                        createdAtEpochMs = item.createdAtEpochMs,
                        sender = item.sender,
                        message = item.message,
                        requestedTrackUri = item.requestedTrackUri,
                    ),
                )
            }

            override suspend fun consume(id: Long) = db.shoutoutDao().markConsumed(id)
        }
    val player =
        AndroidAudioPlayer.fromContext(
            context,
            { settingsRepo.settings.value.audio.duckMode },
            musicControl,
        )
    val assetFactory =
        AssetFactory(
            assetsRoot = assetsRoot,
            tts = ttsClient,
            apiKey = { secureStorage.geminiApiKeys().firstOrNull().orEmpty() },
            ttsModel = {
                settingsRepo.settings.value.ttsModels
                    .first()
            },
            clock = clock,
            routerProvider = { router },
        )

    val director =
        RadioDirector(
            music = musicSource,
            personas =
                object : PersonaSource {
                    override suspend fun all() = personaRepo.observePersonas().first()
                },
            context = contextEngine,
            breaks = breakFactory,
            fallbacks = AssetFallbackSource(File(context.filesDir, "assets/fallback")),
            shoutouts = shoutoutSource,
            logDao = db.broadcastLogDao(),
            player = player,
            settingsRepo = settingsRepo,
            clock = clock,
            scope = appScope,
            telemetry = telemetry,
            breaksCacheDir = breaksCacheDir,
        )

    init {
        syncRedactorSecrets()
        appScope.launch { personaRepo.seedDefaultsIfEmpty() }
        appScope.launch { if (keySlots().isNotEmpty()) runCatching { verifyGeminiKeys() } }
        appScope.launch {
            var lastPersistMs = 0L
            while (true) {
                deviceProbe.poll()
                val health = deviceProbe.health.value
                telemetry.updateDevice(health)
                val metrics = router.metrics()
                telemetry.updateKeyMetrics(metrics)
                if (health.btSpeakerName != null) btDisconnectedAlert = false
                refreshActiveAlerts(health)
                val now = clock.epochMillis()
                if (now - lastPersistMs >= TELEMETRY_PERSIST_MS) {
                    lastPersistMs = now
                    TelemetryPersistence.persist(db, now, health, telemetry.snapshot.value.totalPregen.p95, metrics)
                }
                delay(DEVICE_POLL_MS)
            }
        }
    }

    private fun refreshActiveAlerts(health: com.cavefm.domain.model.DeviceHealth) {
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

    private fun ShoutoutEntity.toItem() =
        ShoutoutItem(
            id = id,
            sender = sender,
            message = message,
            requestedTrackUri = requestedTrackUri,
            createdAtEpochMs = createdAtEpochMs,
            consumed = consumed,
        )

    companion object {
        const val DEVICE_POLL_MS = 30_000L
        private const val TELEMETRY_PERSIST_MS = 15 * 60 * 1000L
    }
}
