package com.cavefm.ui.navigation

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.ui.screens.OnAirScreen
import com.cavefm.ui.screens.normalizeShortcutId
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OnAirPanel(
    container: AppContainer,
    vm: StationViewModel,
    settings: com.cavefm.domain.model.StationSettings,
    spotifyConnected: Boolean,
    personas: List<com.cavefm.domain.model.DjPersona>,
    telemetry: com.cavefm.domain.model.TelemetrySnapshot,
    activeShoutouts: List<com.cavefm.data.db.ShoutoutEntity>,
    onOpenSettings: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenSpotify: () -> Unit,
) {
    val ctx = LocalContext.current
    val greek = LocalConfiguration.current.locales[0].language == "el"
    val scope = rememberCoroutineScope()
    val live by container.telemetry.pipeline.collectAsStateWithLifecycle()
    val canUndo by container.storage.moodReducer.canUndo
        .collectAsStateWithLifecycle()
    val sourceProblem by container.radio.transport.problemState
        .collectAsStateWithLifecycle()
    val musicOnlyTracksLeft by container.storage.scheduleController.musicOnlyTracksState
        .collectAsStateWithLifecycle()
    val demoCompleted by container.radio.demoSource.completed
        .collectAsStateWithLifecycle()
    val recentEvents by container.db
        .ledger()
        .events(0L)
        .collectAsStateWithLifecycle(emptyList())
    val fbRev by container.storage.listenerFeedback.revision
        .collectAsStateWithLifecycle()
    val lastRealBreakId =
        remember(recentEvents) {
            recentEvents.firstOrNull { it.status == "aired" && it.source != "demo" }?.breakId
        }
    val lastRealVote =
        remember(fbRev, lastRealBreakId) {
            lastRealBreakId?.let { container.storage.listenerFeedback.votes()[it] }
        }

    // FIX-07: Reactive 1s ticker while in DEMO so countdown always updates smoothly.
    var demoRemainingSec by remember(settings.musicSource) {
        mutableIntStateOf(
            container.radio.demoSource
                .remainingSeconds()
                .takeIf { it > 0 } ?: 60,
        )
    }
    LaunchedEffect(settings.musicSource, demoCompleted) {
        if (settings.musicSource != "DEMO") return@LaunchedEffect
        while (!demoCompleted) {
            demoRemainingSec =
                container.radio.demoSource
                    .remainingSeconds()
                    .takeIf { it > 0 || container.radio.demoSource.isCompleted } ?: 60
            delay(1000L)
        }
        demoRemainingSec = 0
    }

    var previousSource by remember { mutableStateOf<FavoriteSource?>(null) }
    var favoriteNotice by remember { mutableStateOf<String?>(null) }

    val applySource: (FavoriteSource, Boolean) -> Unit = { target, recordUndo ->
        val curSettings = container.settingsRepo.settings.value
        val onlineTarget = target.type == "SPOTIFY" || target.type == "ICY_STREAM"
        if (curSettings.offlineStrict && onlineTarget) {
            favoriteNotice =
                if (greek) {
                    "Αυστηρή λειτουργία offline — η πηγή ${target.name} απαιτεί δίκτυο."
                } else {
                    "Strict offline mode — ${target.name} requires network access."
                }
        } else {
            scope.launch {
                favoriteNotice = null
                if (target.type == "LOCAL_FOLDER" && target.uri.isNotBlank()) {
                    val granted =
                        withContext(Dispatchers.IO) {
                            ctx.contentResolver.persistedUriPermissions.any { it.uri.toString() == target.uri && it.isReadPermission }
                        }
                    if (!granted) {
                        favoriteNotice =
                            if (greek) {
                                "Η άδεια για «${target.name}» ανακλήθηκε — η τρέχουσα πηγή παραμένει ενεργή. Επίλεξε ξανά φάκελο."
                            } else {
                                "Permission for ${target.name} was revoked — keeping current source. Re-select folder."
                            }
                        return@launch
                    }
                }
                if (recordUndo) {
                    val curUri =
                        when (curSettings.musicSource) {
                            "LOCAL_FOLDER" -> container.radio.localFolderSource.treeUri()
                            "ICY_STREAM" -> curSettings.icyStreamUrl
                            else -> ""
                        }
                    previousSource = FavoriteSource(curSettings.musicSource.replace('_', ' '), curSettings.musicSource, curUri)
                }
                vm.clearPreviousTrack()
                if (target.type == "LOCAL_FOLDER" && target.uri.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        container.radio.localFolderSource.selectFolder(target.uri, curSettings.allowSourceMetadataToAi)
                    }
                }
                container.settingsRepo.update { s ->
                    s.copy(
                        musicSource = target.type,
                        icyStreamUrl = if (target.type == "ICY_STREAM" && target.uri.isNotBlank()) target.uri else s.icyStreamUrl,
                    )
                }
                val mtype = MusicSourceType.entries.find { it.name == target.type } ?: MusicSourceType.SPOTIFY
                container.radio.selectMusicSource(mtype)
            }
        }
    }

    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        container.radio.localFolderSource.selectFolder(uri.toString(), settings.allowSourceMetadataToAi)
                    }
                    favoriteNotice = null
                    vm.clearPreviousTrack()
                    container.settingsRepo.update { it.copy(musicSource = MusicSourceType.LOCAL_FOLDER.name) }
                    container.radio.selectMusicSource(MusicSourceType.LOCAL_FOLDER)
                }
            }
        }

    val startDemo: () -> Unit = {
        vm.clearPreviousTrack()
        container.settingsRepo.update { it.copy(musicSource = MusicSourceType.DEMO.name) }
        container.radio.selectMusicSource(MusicSourceType.DEMO)
        container.radio.demoSource.start()
        vm.startStation()
    }

    val cycleDj: () -> Unit = {
        val enabled = personas.filter { it.enabled }.map { it.name }
        if (enabled.isNotEmpty()) {
            val cur = vm.state.value.broadcasterOverride
            val idx = if (cur == null) 0 else (enabled.indexOf(cur) + 1)
            vm.setBroadcaster(if (idx in enabled.indices) enabled[idx] else null)
        }
    }

    OnAirScreen(
        onUndoMood = if (canUndo) ({ container.settingsRepo.update(container.storage.moodReducer::undo) }) else null,
        pipeline = live,
        vm = vm,
        rmsLevel = container.player.rmsLevel,
        personas = personas,
        btSpeakerName = telemetry.device.btSpeakerName,
        settings = settings,
        connected = spotifyConnected,
        onSetup = onOpenSettings,
        pendingShoutouts = activeShoutouts.size,
        onOpenSpotify = onOpenSpotify,
        sourceProblem = sourceProblem,
        onRefolder = { folderPicker.launch(null) },
        onShortcut = { key ->
            when (normalizeShortcutId(key)) {
                "change_dj" -> cycleDj()
                "skit" -> vm.playSkit()
                "stinger" -> vm.dropStinger()
                "force_break" -> vm.forceBreak()
                "music_only" -> container.storage.scheduleController.startMusicOnly(15)
                "kiosk" -> vm.toggleKiosk()
                "demo" -> startDemo()
            }
        },
        musicOnlyTracksStart = { n ->
            val midTrack =
                (
                    vm.state.value.currentTrack
                        ?.progressMs ?: 0L
                ) > 5_000L
            container.storage.scheduleController.startMusicOnlyTracks(n, startFromNextFullTrack = midTrack)
        },
        musicOnlyTracksLeft = musicOnlyTracksLeft,
        musicOnlyTracksCancel = { container.storage.scheduleController.cancelMusicOnlyTracks() },
        demoCompleted = demoCompleted,
        demoRemainingSec = demoRemainingSec,
        demoReturnSourceLabel =
            container.radio.transport
                .demoReturnSource()
                ?.name
                ?.replace('_', ' '),
        previousSource = previousSource,
        activeFolderUri = container.radio.localFolderSource.treeUri(),
        favoriteNotice = favoriteNotice,
        onSelectFavorite = { fav -> applySource(fav, true) },
        onSaveCurrentFavorite = { name ->
            val uri =
                when (settings.musicSource) {
                    "LOCAL_FOLDER" -> container.radio.localFolderSource.treeUri()
                    "ICY_STREAM" -> settings.icyStreamUrl
                    else -> ""
                }
            container.settingsRepo.update { s ->
                s.copy(favoriteSources = (s.favoriteSources + FavoriteSource(name, s.musicSource, uri)).takeLast(6))
            }
        },
        onRenameFavorite = { idx, name ->
            container.settingsRepo.update { s ->
                val list = s.favoriteSources.toMutableList()
                if (idx in list.indices) list[idx] = list[idx].copy(name = name)
                s.copy(favoriteSources = list)
            }
        },
        onDeleteFavorite = { idx ->
            container.settingsRepo.update { s ->
                s.copy(favoriteSources = s.favoriteSources.filterIndexed { i, _ -> i != idx })
            }
        },
        onUndoSource = {
            previousSource?.let { prev ->
                previousSource = null
                applySource(prev, false)
            }
        },
        onWhyNoDj = onOpenHealth,
        icyFallbackActive = container.radio.transport.icyFallbackActive(),
        onReturnToStream = container.radio.transport::returnToStream,
        lastAiredBreakId = lastRealBreakId,
        lastAiredVote = lastRealVote,
        onQuickVote = { id, dir -> container.storage.listenerFeedback.vote(id, dir) },
        onSelectMood = { preset ->
            container.settingsRepo.update { container.storage.moodReducer.apply(it, preset) }
        },
        quietRemaining = container.storage.scheduleController::musicOnlyRemainingSec,
        onStartSleepTimer = { mins ->
            if (mins > 0) {
                container.storage.scheduleController.startMusicOnly(mins)
            } else {
                container.storage.scheduleController.cancelMusicOnly()
            }
            container.director.wake()
        },
        onStartDemo = startDemo,
    )
}
