package com.cavefm.di

import android.content.Context
import androidx.room.Room
import com.cavefm.audio.playback.AndroidAudioPlayer
import com.cavefm.audio.playback.MusicControl
import com.cavefm.brain.GeminiLlmClient
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.KeySlot
import com.cavefm.brain.PromptBuilder
import com.cavefm.brain.ScriptGenerator
import com.cavefm.core.SecureStorage
import com.cavefm.core.SharedPreferencesStore
import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.data.repo.PersonaRepository
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ShoutoutItem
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    private fun keySlots(): List<KeySlot> = secureStorage.geminiApiKeys().mapIndexed { i, key -> KeySlot("key_$i", key) }

    var router: GeminiRouter =
        GeminiRouter(
            keySlots(),
            settingsRepo.settings.value.llmModels,
            settingsRepo.settings.value.ttsModels,
            clock,
        )
        private set
    private val prompts = PromptBuilder()
    var scriptGenerator: ScriptGenerator = ScriptGenerator(GeminiLlmClient(http), router, prompts, clock)
        private set
    val ttsClient = GeminiTtsClient(http)
    val breakFactory = LiveBreakFactory(scriptGenerator, router, ttsClient, File(context.cacheDir, "breaks"), clock)

    /** Rebuilds router + script generator after BYOK keys change. */
    fun refreshKeys() {
        router =
            GeminiRouter(
                keySlots(),
                settingsRepo.settings.value.llmModels,
                settingsRepo.settings.value.ttsModels,
                clock,
            )
        scriptGenerator = ScriptGenerator(GeminiLlmClient(http), router, prompts, clock)
        breakFactory.refresh(scriptGenerator, router)
    }

    val spotifyAuth = SpotifyAuthManager(http, secureStorage, clock)
    val spotifyApi = SpotifyApiClient(http, spotifyAuth)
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
    val player =
        AndroidAudioPlayer.fromContext(
            context,
            settingsRepo.settings.value.audio.duckMode,
            musicControl,
        )
    val assetFactory =
        AssetFactory(
            assetsRoot = File(context.filesDir, "assets"),
            tts = ttsClient,
            apiKey = { secureStorage.geminiApiKeys().firstOrNull().orEmpty() },
            ttsModel = {
                settingsRepo.settings.value.ttsModels
                    .first()
            },
            clock = clock,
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
            shoutouts =
                object : ShoutoutSource {
                    override suspend fun pending() =
                        db
                            .shoutoutDao()
                            .observePending()
                            .first()
                            .map { it.toItem() }

                    override suspend fun consume(id: Long) = db.shoutoutDao().markConsumed(id)
                },
            logDao = db.broadcastLogDao(),
            player = player,
            settingsRepo = settingsRepo,
            clock = clock,
            scope = appScope,
        )

    init {
        appScope.launch { personaRepo.seedDefaultsIfEmpty() }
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
}
