package com.cavefm.di

import android.content.Context
import androidx.room.withTransaction
import com.cavefm.audio.playback.AndroidAudioPlayer
import com.cavefm.audio.playback.MusicControl
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.music.CaveFmMediaListener
import com.cavefm.music.DemoMusicSource
import com.cavefm.music.IcyStreamMusicSource
import com.cavefm.music.LocalFolderMusicSource
import com.cavefm.music.MediaSessionTrackSensor
import com.cavefm.music.SpotifyApiClient
import com.cavefm.music.SpotifyAuthManager
import com.cavefm.music.SwitchableMusicSource
import com.cavefm.radio.AssetFallbackSource
import com.cavefm.radio.ContextEngine
import com.cavefm.radio.LivePlaybackPriorityGate
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.PersonaSource
import com.cavefm.radio.RadioDirector
import com.cavefm.radio.ShoutoutSource
import com.cavefm.telemetry.TelemetryCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

/** Radio sub-graph: music sources, context engine, audio player, priority gate, and RadioDirector. */
class RadioGraph(
    context: Context,
    storage: StorageGraph,
    ai: AiGraph,
    http: OkHttpClient,
    clock: TimeProvider,
    appScope: CoroutineScope,
    telemetry: TelemetryCollector,
    // NEW-18: voice deviation per confirmed output category.
    voiceGainFor: () -> Float = { 1f },
) {
    val spotifyAuth =
        SpotifyAuthManager(
            http,
            storage.secureStorage,
            clock,
            offlineStrict = { storage.settingsRepo.settings.value.offlineStrict },
        )
    val spotifyApi =
        SpotifyApiClient(
            http,
            spotifyAuth,
            clock = clock,
            logger = storage.logger,
            offlineStrict = { storage.settingsRepo.settings.value.offlineStrict },
        )

    val spotifyMusicSource: MusicSource =
        object : MusicSource {
            override val type = MusicSourceType.SPOTIFY

            override suspend fun state() = spotifyApi.state()

            override suspend fun nextInQueue() = spotifyApi.nextInQueue()

            override suspend fun playContext(uri: String?) = spotifyApi.play(uri)
        }

    val demoSource = DemoMusicSource(clock)

    val localFolderSource =
        LocalFolderMusicSource(
            store = storage.prefsStore,
            clock = clock,
            permissionCheck = { uri ->
                context.contentResolver.persistedUriPermissions.any { it.uri.toString() == uri && it.isReadPermission }
            },
            folderScanner = com.cavefm.music.AndroidLibrary(context)::scan,
            lazyScan = true,
        )

    val mediaSessionSensor =
        MediaSessionTrackSensor(
            isListenerPermitted = {
                val enabled =
                    android.provider.Settings.Secure
                        .getString(
                            context.contentResolver,
                            "enabled_notification_listeners",
                        ).orEmpty()
                context.packageName in enabled
            },
            allowsAiMetadata = { storage.settingsRepo.settings.value.allowSourceMetadataToAi },
        ).also { CaveFmMediaListener.sensor = it }

    val icySource =
        IcyStreamMusicSource(
            http = http,
            streamUrlProvider = { storage.settingsRepo.settings.value.icyStreamUrl },
            allowsAiMetadata = { storage.settingsRepo.settings.value.allowSourceMetadataToAi },
            clock = clock,
            offlineStrict = { storage.settingsRepo.settings.value.offlineStrict },
        )

    val musicSource = SwitchableMusicSource(spotifyMusicSource)

    val transport by lazy { com.cavefm.music.StationTransport(context, this, storage, appScope, clock) }

    fun selectMusicSource(type: MusicSourceType) = transport.select(type)

    internal fun activate(type: MusicSourceType) {
        val next =
            when (type) {
                MusicSourceType.SPOTIFY -> spotifyMusicSource
                MusicSourceType.DEMO -> demoSource.apply { stop() }
                MusicSourceType.LOCAL_FOLDER -> localFolderSource
                MusicSourceType.MEDIA_SESSION -> mediaSessionSensor
                MusicSourceType.ICY_STREAM -> icySource
            }
        musicSource.switchTo(next)
        director.sourceChanged()
    }

    val musicControl: MusicControl =
        com.cavefm.music.BreakMusicControl(
            generation = { transport.sessionId },
            pausePlaying = {
                if (musicSource.type == MusicSourceType.SPOTIFY) {
                    spotifyApi.state()?.isPlaying == true && spotifyApi.pause()
                } else {
                    transport.pause()
                }
            },
            resumePlaying = {
                if (musicSource.type == MusicSourceType.SPOTIFY)spotifyApi.play(null) else transport.resume()
            },
        )

    val contextEngine = ContextEngine(http, storage.settingsRepo, storage.db.usedHeadlineDao(), clock)

    val shoutoutSource: ShoutoutSource =
        object : ShoutoutSource {
            override suspend fun pending() =
                storage.db
                    .shoutoutDao()
                    .observePending()
                    .first()
                    .filter {
                        val now = clock.epochMillis()
                        it.failure == null &&
                            (it.expiresMs == null || it.expiresMs > now) &&
                            (it.windowEndMs == null || it.windowEndMs > now)
                    }.map { it.toItem() }

            override suspend fun insert(item: ShoutoutItem): Long =
                storage.db.shoutoutDao().insert(
                    ShoutoutEntity(
                        createdAtEpochMs = item.createdAtEpochMs,
                        sender = item.sender,
                        message = item.message,
                        requestedTrackUri = item.requestedTrackUri,
                        windowStartMs = item.windowStartMs,
                        windowEndMs = item.windowEndMs,
                        autoDedication = item.isAutoDedication,
                        allowAiProvider = item.allowAiProvider,
                        requestId = item.requestId,
                    ),
                )

            override suspend fun undo(id: Long) = storage.db.shoutoutDao().markConsumed(id)

            override suspend fun consume(id: Long) = storage.db.shoutoutDao().markConsumed(id)

            override suspend fun recordFailure(
                id: Long,
                reason: String,
            ) = storage.db.ledger().failed(id, reason)
        }

    val player =
        AndroidAudioPlayer.fromContext(
            context,
            { storage.settingsRepo.settings.value.audio.duckMode },
            musicControl,
            night = {
                val zone = java.time.ZoneId.of(storage.settingsRepo.settings.value.timezone)
                val h = clock.now(zone).hour
                h >= 23 || h < 7
            },
        )

    val priorityGate = LivePlaybackPriorityGate(player)

    val director =
        RadioDirector(
            music = musicSource,
            personas =
                object : PersonaSource {
                    override suspend fun all() = storage.personaRepo.observePersonas().first()
                },
            context = contextEngine,
            breaks = ai.breakFactory,
            fallbacks = AssetFallbackSource(File(storage.assetsRoot, "fallback")),
            shoutouts = shoutoutSource,
            logDao = storage.db.broadcastLogDao(),
            player = player,
            settingsRepo = storage.settingsRepo,
            clock = clock,
            scope = appScope,
            telemetry = telemetry,
            schedule = storage.scheduleController,
            continuity =
                com.cavefm.radio.StationContinuity(
                    storage.djMemory,
                    storage.callerSeries,
                    com.cavefm.radio.HourlyDebateScheduler(storage.prefsStore, clock),
                    clock,
                ),
            breaksCacheDir = storage.breaksCacheDir,
            history = storage.db.listeningHistoryDao(),
            voiceGainFor = voiceGainFor,
            transaction = { block -> storage.db.withTransaction { block() } },
        )

    init {
        appScope.launch { mediaSessionSensor.current.collect { if (musicSource.type == MusicSourceType.MEDIA_SESSION)director.wake() } }
    }

    private fun ShoutoutEntity.toItem() =
        ShoutoutItem(
            id = id,
            sender = sender,
            message = message,
            requestedTrackUri = requestedTrackUri,
            createdAtEpochMs = createdAtEpochMs,
            consumed = consumed,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs,
            isAutoDedication = autoDedication,
            allowAiProvider = allowAiProvider,
            requestId = requestId,
        )
}
