package com.cavefm.ui.navigation

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cavefm.MainActivity
import com.cavefm.di.AppContainer
import com.cavefm.radio.ShoutoutStatusResolver
import com.cavefm.ui.components.AlertBanner
import com.cavefm.ui.viewmodel.StationViewModel
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemViewModel
import kotlinx.coroutines.launch

/** Five-screen studio console with live NavHost (Onboarding as real destination) and EL/EN a11y bar. */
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
    val activeShoutouts =
        remember(pendingShoutouts) {
            val now = container.clock.epochMillis()
            pendingShoutouts.filter { ShoutoutStatusResolver.isActiveCountable(it, now) }
        }
    val spotifyConnected by container.spotifyAuth.connected.collectAsStateWithLifecycle()
    val spotifyAuthGen by container.spotifyAuth.authGeneration.collectAsStateWithLifecycle()
    val spotifyAuthError by container.spotifyAuth.lastError.collectAsStateWithLifecycle()
    val debugLogs by container.logger.entries.collectAsStateWithLifecycle()
    val historyEntries by container.db
        .listeningHistoryDao()
        .observeAll()
        .collectAsStateWithLifecycle(emptyList())
    val guestDedications by container.db
        .guestDedicationDao()
        .observeAll()
        .collectAsStateWithLifecycle(emptyList())

    LaunchedEffect(spotifyConnected, spotifyAuthGen) { systemVm.refreshSpotifyProfile(spotifyConnected) }
    val activity = LocalActivity.current as? MainActivity
    LaunchedEffect(stationState.kiosk) { activity?.setKioskImmersive(stationState.kiosk) }

    val startRoute =
        remember {
            val needsOnboarding =
                !settings.onboardingCompleted && !spotifyConnected && systemState.geminiKeys.isEmpty()
            if (needsOnboarding) ROUTE_ONBOARDING else Destination.OnAir.name
        }

    var doctorReport by remember { mutableStateOf<com.cavefm.telemetry.DoctorReport?>(null) }
    var systemTargetTab by rememberSaveable { mutableStateOf<String?>(null) }
    var vaultFocus by rememberSaveable { mutableStateOf<String?>(null) }
    var vaultFocusNonce by rememberSaveable { mutableLongStateOf(0L) }
    var studioPreviewNonce by rememberSaveable { mutableLongStateOf(0L) }

    val openSystemSection: (String, String?) -> Unit = { tab, focus ->
        systemTargetTab = tab
        vaultFocus = focus
        vaultFocusNonce++
        nav.navigate(Destination.Settings.name) { launchSingleTop = true }
    }
    val openVault: (String?) -> Unit = { focus -> openSystemSection("Vault", focus) }
    val connectSpotify: (String?, Boolean) -> Unit = { inlineClientId, preferApp ->
        inlineClientId?.replace(Regex("\\s+"), "")?.takeIf { it.isNotBlank() }?.let(systemVm::saveSpotifyClientId)
        if (container.spotifyAuth.clientId.isBlank()) {
            openVault("spotify")
        } else {
            ConsoleActions.launchSpotifyAuth(context, container, preferSpotifyApp = preferApp)
        }
    }

    val isOnboarding = currentRoute == ROUTE_ONBOARDING
    Scaffold(
        topBar = {
            if (!isOnboarding && !stationState.kiosk && alerts.isNotEmpty()) {
                AlertBanner(
                    alerts = alerts,
                    onInspect = { openSystemSection("Health", null) },
                    onFix = { alert ->
                        NavWiringHelpers.handleAlertFix(
                            alert,
                            systemVm,
                            { connectSpotify(null, true) },
                            openVault,
                            { openSystemSection("Health", null) },
                        )
                    },
                )
            }
        },
        bottomBar = {
            if (!isOnboarding && !stationState.kiosk) {
                CaveFmBottomBar(
                    currentRoute = currentRoute,
                    stationState = stationState,
                    onSelect = { dest -> nav.navigate(dest.name) { launchSingleTop = true } },
                    onStop = vm::stopStation,
                )
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = startRoute, modifier = Modifier.padding(padding)) {
            composable(ROUTE_ONBOARDING) {
                NavWiringHelpers.OnboardingRoute(
                    container = container,
                    vm = vm,
                    hasKeys = systemState.geminiKeys.isNotEmpty(),
                    spotifyConnected = spotifyConnected,
                    onOpenVault = { focus ->
                        systemTargetTab = "Vault"
                        vaultFocus = focus
                        vaultFocusNonce++
                        nav.navigate(Destination.Settings.name) { launchSingleTop = true }
                    },
                    onOpenStudioWithPreview = {
                        studioPreviewNonce++
                        nav.navigate(Destination.Studio.name) { launchSingleTop = true }
                    },
                    onEnterStudio = { nav.navigate(Destination.Studio.name) { launchSingleTop = true } },
                    onConnectSpotify = { connectSpotify(null, true) },
                    onOtherSources = { openSystemSection("Tuning", null) },
                    onDoneToOnAir = {
                        nav.navigate(Destination.OnAir.name) {
                            popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(Destination.OnAir.name) {
                OnAirPanel(
                    container = container,
                    vm = vm,
                    settings = settings,
                    spotifyConnected = spotifyConnected,
                    personas = personas,
                    telemetry = telemetry,
                    activeShoutouts = activeShoutouts,
                    onOpenSettings = { openSystemSection("Tuning", null) },
                    onOpenHealth = { openSystemSection("Health", null) },
                    onOpenSpotify = { ConsoleActions.openSpotify(context) },
                )
            }
            composable(Destination.Playlists.name) {
                PlaylistsPanel(
                    container = container,
                    stationState = stationState,
                    spotifyConnected = spotifyConnected,
                    spotifyAuthGen = spotifyAuthGen,
                    personas = personas,
                    historyEntries = historyEntries,
                    onConnectSpotify = { connectSpotify(null, true) },
                    onPlayPlaylist = { pl -> scope.launch { ConsoleActions.playPlaylistOrLaunch(context, container, pl) } },
                    onPlayTracks = { tracks -> scope.launch { ConsoleActions.playTracksOrLaunch(context, container, tracks) } },
                    onAssign = { p, pl ->
                        scope.launch {
                            container.personaRepo.upsert(p.copy(assignedPlaylistUri = pl.uri, assignedPlaylistName = pl.name))
                        }
                    },
                )
            }
            composable(Destination.Studio.name) {
                StudioTabPanel(
                    container = container,
                    stationState = stationState,
                    studioState = studioState,
                    studioVm = studioVm,
                    settings = settings,
                    personas = personas,
                    pendingShoutouts = pendingShoutouts,
                    activeShoutouts = activeShoutouts,
                    guestDedications = guestDedications,
                    starterPreviewNonce = studioPreviewNonce,
                    hasKeys = systemState.geminiKeys.isNotEmpty(),
                    onRouteOnAir = { nav.navigate(Destination.OnAir.name) { launchSingleTop = true } },
                )
            }
            composable(Destination.Transcripts.name) {
                HistoryPanel(
                    container,
                    settings,
                    (transcripts + saved).distinctBy { it.id },
                    debugLogs,
                    onOpenWhyNotAired = { openSystemSection("Health", null) },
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
                    onRelaunchOnboarding = { nav.navigate(ROUTE_ONBOARDING) { launchSingleTop = true } },
                    initialTab = systemTargetTab,
                    vaultFocus = vaultFocus,
                    vaultFocusNonce = vaultFocusNonce,
                    onOpenVault = openVault,
                    onBack = if (nav.previousBackStackEntry != null) ({ nav.popBackStack() }) else null,
                )
            }
        }
    }
}
