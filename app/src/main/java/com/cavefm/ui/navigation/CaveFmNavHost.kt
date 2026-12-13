package com.cavefm.ui.navigation

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cavefm.MainActivity
import com.cavefm.di.AppContainer
import com.cavefm.ui.components.AlertBanner
import com.cavefm.ui.components.MiniOnAirBar
import com.cavefm.ui.screens.OnAirScreen
import com.cavefm.ui.screens.PlaylistsScreen
import com.cavefm.ui.screens.StudioScreen
import com.cavefm.ui.screens.TranscriptsScreen
import com.cavefm.ui.theme.CavernNavyDeep
import com.cavefm.ui.viewmodel.PlaylistsViewModel
import com.cavefm.ui.viewmodel.StationViewModel
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemViewModel
import kotlinx.coroutines.launch
import java.io.File

private enum class Destination(
    val label: String,
    val icon: ImageVector,
) {
    OnAir("On Air", Icons.Default.Mic),
    Playlists("Playlists", Icons.Default.LibraryMusic),
    Studio("Studio", Icons.Default.GraphicEq),
    Transcripts("Logs", Icons.AutoMirrored.Filled.ReceiptLong),
    Settings("System", Icons.Default.Settings),
}

/** Five-screen studio console with bottom nav, global alerts, and Mini On-Air bar. */
@Composable
fun CaveFmNavHost(
    container: AppContainer,
    vm: StationViewModel,
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val studioVm: StudioViewModel = viewModel(factory = StudioViewModel.factory(container))
    val systemVm: SystemViewModel = viewModel(factory = SystemViewModel.factory(container))

    val personas by container.personaRepo.observePersonas().collectAsStateWithLifecycle(emptyList())
    val saved by container.db
        .ledger()
        .saved()
        .collectAsStateWithLifecycle(emptyList())
    val transcripts by container.db
        .broadcastLogDao()
        .recent(100)
        .collectAsStateWithLifecycle(emptyList())
    val telemetry by container.telemetry.snapshot.collectAsStateWithLifecycle()
    val alerts by container.activeAlerts.collectAsStateWithLifecycle()
    val settings by container.settingsRepo.settings.collectAsStateWithLifecycle()
    val stationState by vm.state.collectAsStateWithLifecycle()
    val studioState by studioVm.state.collectAsStateWithLifecycle()
    val systemState by systemVm.state.collectAsStateWithLifecycle()
    val pendingShoutouts by container.db
        .shoutoutDao()
        .observePending()
        .collectAsStateWithLifecycle(emptyList())
    val spotifyConnected by container.spotifyAuth.connected.collectAsStateWithLifecycle()
    val spotifyAuthGen by container.spotifyAuth.authGeneration.collectAsStateWithLifecycle()
    val spotifyAuthError by container.spotifyAuth.lastError.collectAsStateWithLifecycle()
    val debugLogs by container.logger.entries.collectAsStateWithLifecycle()

    LaunchedEffect(spotifyConnected, spotifyAuthGen) { systemVm.refreshSpotifyProfile(spotifyConnected) }
    val activity = LocalActivity.current as? MainActivity
    LaunchedEffect(stationState.kiosk) { activity?.setKioskImmersive(stationState.kiosk) }

    val connectSpotify: (String?, Boolean) -> Unit = { inlineClientId, preferApp ->
        inlineClientId?.replace(Regex("\\s+"), "")?.takeIf { it.isNotBlank() }?.let(systemVm::saveSpotifyClientId)
        if (container.spotifyAuth.clientId.isBlank()) {
            nav.navigate(Destination.Settings.name) { launchSingleTop = true }
        } else {
            ConsoleActions.launchSpotifyAuth(context, container, preferSpotifyApp = preferApp)
        }
    }

    var showOnboarding by remember {
        mutableStateOf(
            !settings.onboardingCompleted && !spotifyConnected && systemState.geminiKeys.isEmpty(),
        )
    }
    var doctorReport by remember { mutableStateOf<com.cavefm.telemetry.DoctorReport?>(null) }

    if (showOnboarding) {
        NavWiringHelpers.OnboardingOverlay(
            container,
            vm,
            studioVm,
            systemState.geminiKeys.isNotEmpty(),
            spotifyConnected,
            { nav.navigate(it) { launchSingleTop = true } },
            { showOnboarding = false },
        )
        return
    }

    Scaffold(
        topBar = {
            if (!stationState.kiosk && alerts.isNotEmpty()) {
                AlertBanner(
                    alerts = alerts,
                    onInspect = { nav.navigate(Destination.Settings.name) },
                    onFix = { alert ->
                        NavWiringHelpers.handleAlertFix(
                            alert,
                            systemVm,
                            { connectSpotify(null, true) },
                            { nav.navigate(Destination.Settings.name) },
                        )
                    },
                )
            }
        },
        bottomBar = {
            if (!stationState.kiosk) {
                Column {
                    if (currentRoute != Destination.OnAir.name) {
                        MiniOnAirBar(stationState, onOpenOnAir = { nav.navigate(Destination.OnAir.name) }, onStop = vm::stopStation)
                    }
                    NavigationBar(containerColor = CavernNavyDeep) {
                        Destination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = currentRoute == dest.name,
                                onClick = { nav.navigate(dest.name) { launchSingleTop = true } },
                                icon = { Icon(dest.icon, dest.label) },
                                label = { Text(dest.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Destination.OnAir.name, modifier = Modifier.padding(padding)) {
            composable(Destination.OnAir.name) {
                val live by container.telemetry.pipeline.collectAsStateWithLifecycle()
                OnAirScreen(
                    pipeline = live,
                    vm = vm,
                    rmsLevel = container.player.rmsLevel,
                    personas = personas,
                    btSpeakerName = telemetry.device.btSpeakerName,
                    settings = settings,
                    connected = spotifyConnected,
                    onSetup = { nav.navigate(Destination.Settings.name) },
                    pendingShoutouts = pendingShoutouts.size,
                    onOpenSpotify = { ConsoleActions.openSpotify(context) },
                    onSelectMood = { preset ->
                        container.settingsRepo.update { container.storage.moodReducer.apply(it, preset) }
                    },
                    quietRemaining = container.storage.scheduleController::musicOnlyRemainingSec,
                    onStartSleepTimer = { mins ->
                        if (mins >
                            0
                        ) {
                            container.storage.scheduleController.startMusicOnly(mins)
                        } else {
                            container.storage.scheduleController.cancelMusicOnly()
                        }
                        container.director.wake()
                    },
                    onStartDemo = {
                        container.settingsRepo.update { it.copy(musicSource = "DEMO") }
                        container.radio.selectMusicSource(com.cavefm.radio.MusicSourceType.DEMO)
                        vm.startStation()
                    },
                )
            }
            composable(Destination.Playlists.name) {
                val playlistsVm: PlaylistsViewModel =
                    viewModel(factory = viewModelFactory { initializer { PlaylistsViewModel(container) } })
                PlaylistsScreen(
                    vm = playlistsVm,
                    currentTrack = stationState.currentTrack,
                    spotifyConnected = spotifyConnected,
                    authGeneration = spotifyAuthGen,
                    personas = personas,
                    onConnectSpotify = { connectSpotify(null, true) },
                    onPlayPlaylist = { pl -> scope.launch { ConsoleActions.playPlaylistOrLaunch(context, container, pl) } },
                    onPlayTracks = { tracks -> scope.launch { ConsoleActions.playTracksOrLaunch(context, container, tracks) } },
                    onAssign = { p, pl ->
                        scope.launch { container.personaRepo.upsert(p.copy(assignedPlaylistUri = pl.uri, assignedPlaylistName = pl.name)) }
                    },
                )
            }
            composable(Destination.Studio.name) {
                StudioScreen(
                    station = stationState,
                    settings = settings,
                    onRoute = { nav.navigate(Destination.OnAir.name) { launchSingleTop = true } },
                    personas = personas,
                    assetCounts = studioState.assetCounts,
                    building = studioState.building,
                    buildProgress = studioState.buildProgress,
                    onBuildMissing = studioVm::buildMissing,
                    onCancelBuild = studioVm::cancelBuild,
                    onRegenerate = studioVm::regenerate,
                    onPreviewScript = { studioVm.previewScript(context.filesDir, it) },
                    onAudition = { studioVm.audition(it, settings) },
                    onSavePersona = studioVm::savePersona,
                    onDeletePersona = studioVm::deletePersona,
                    auditioning = studioState.auditioning,
                    auditionResult = studioState.auditionResult,
                    preview = studioState.pipeline,
                    onCompare = studioVm::compare,
                    onRepair = studioVm::repair,
                    inspections = studioState.inspections,
                    extras = {
                        com.cavefm.ui.screens
                            .ProductionTools(container, settings, personas)
                    },
                    formatClockConfig = settings.formatClock,
                    pendingShoutouts = pendingShoutouts,
                    onCancelShoutout = { id -> scope.launch { container.db.ledger().cancel(id) } },
                    onRetryShoutout = { id ->
                        scope.launch { container.db.ledger().retry(id, container.clock.epochMillis() + 3600_000L, 1L) }
                    },
                )
            }
            composable(Destination.Transcripts.name) {
                TranscriptsScreen(
                    entries = (transcripts + saved).distinctBy { it.id },
                    debugLogs = debugLogs,
                    onReplay = { entry ->
                        (entry.savedPath ?: entry.audioFilePath)?.let { path ->
                            scope.launch { ConsoleActions.playWavFile(container, File(path)) }
                        }
                    },
                    diagnostics = { ConsoleActions.diagnostics(context, container, it) },
                    onSharePreview = { ConsoleActions.shareDiagnostics(context, it) },
                    onShareWav = { entry -> (entry.savedPath ?: entry.audioFilePath)?.let { ConsoleActions.shareClip(context, File(it)) } },
                    onBookmark = { entry -> scope.launch { NavWiringHelpers.toggleBookmark(container, entry) } },
                    onShareQuote = { entry ->
                        scope.launch { ConsoleActions.shareClip(context, NavWiringHelpers.exportQuoteCard(container, entry, settings)) }
                    },
                )
            }
            composable(Destination.Settings.name) {
                SystemTabPanel(
                    context = context,
                    container = container,
                    stationState = stationState,
                    telemetry = telemetry,
                    settings = settings,
                    systemState = systemState,
                    systemVm = systemVm,
                    studioVm = studioVm,
                    spotifyConnected = spotifyConnected,
                    spotifyAuthError = spotifyAuthError,
                    connectSpotify = connectSpotify,
                    doctorReport = doctorReport,
                    onDoctorReport = { doctorReport = it },
                    onRelaunchOnboarding = { showOnboarding = true },
                )
            }
        }
    }
}
