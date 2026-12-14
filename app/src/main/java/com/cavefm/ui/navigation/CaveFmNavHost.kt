package com.cavefm.ui.navigation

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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cavefm.MainActivity
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.di.AppContainer
import com.cavefm.ui.components.AlertBanner
import com.cavefm.ui.components.MiniOnAirBar
import com.cavefm.ui.screens.OnAirScreen
import com.cavefm.ui.screens.PlaylistsScreen
import com.cavefm.ui.screens.StudioScreen
import com.cavefm.ui.screens.TelemetrySettingsScreen
import com.cavefm.ui.screens.TranscriptsScreen
import com.cavefm.ui.theme.CavernNavyDeep
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    val personas by container.personaRepo.observePersonas().collectAsStateWithLifecycle(emptyList())
    val transcripts by container.db
        .broadcastLogDao()
        .recent(100)
        .collectAsStateWithLifecycle(emptyList())
    val telemetry by container.telemetry.snapshot.collectAsStateWithLifecycle()
    val alerts by container.activeAlerts.collectAsStateWithLifecycle()
    val settings by container.settingsRepo.settings.collectAsStateWithLifecycle()
    val stationState by vm.state.collectAsStateWithLifecycle()
    val pendingShoutouts by container.db
        .shoutoutDao()
        .observePending()
        .collectAsStateWithLifecycle(emptyList())
    val spotifyConnected by container.spotifyAuth.connected.collectAsStateWithLifecycle()
    val spotifyAuthGen by container.spotifyAuth.authGeneration.collectAsStateWithLifecycle()
    val spotifyAuthError by container.spotifyAuth.lastError.collectAsStateWithLifecycle()
    val debugLogs by container.logger.entries.collectAsStateWithLifecycle()

    var assetCounts by remember { mutableStateOf(container.assetFactory.counts()) }
    var building by remember { mutableStateOf(false) }
    var buildProgress by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var auditioning by remember { mutableStateOf(false) }
    var auditionResult by remember { mutableStateOf<String?>(null) }
    var verifyResults by remember { mutableStateOf<List<KeyVerifyResult>>(emptyList()) }
    var geminiKeys by remember { mutableStateOf(container.secureStorage.geminiApiKeys()) }
    var spotifyClientId by remember { mutableStateOf(container.secureStorage.spotifyClientId) }
    var spotifyUserName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(spotifyConnected, spotifyAuthGen) {
        if (spotifyConnected) {
            spotifyUserName = runCatching { container.spotifyApi.currentUserDisplayName() }.getOrNull()
        }
    }
    val activity = context as? MainActivity
    LaunchedEffect(stationState.kiosk) { activity?.setKioskImmersive(stationState.kiosk) }

    val saveSpotifyClientId: (String) -> Unit = { raw ->
        val cleaned = raw.replace(Regex("\\s+"), "")
        container.secureStorage.spotifyClientId = cleaned
        container.syncRedactorSecrets()
        spotifyClientId = cleaned
    }

    val connectSpotify: (String?, Boolean) -> Unit = { inlineClientId, preferApp ->
        inlineClientId?.replace(Regex("\\s+"), "")?.takeIf { it.isNotBlank() }?.let(saveSpotifyClientId)
        if (container.spotifyAuth.clientId.isBlank()) {
            nav.navigate(Destination.Settings.name) { launchSingleTop = true }
        } else {
            ConsoleActions.launchSpotifyAuth(context, container, preferSpotifyApp = preferApp)
        }
    }

    Scaffold(
        topBar = {
            if (!stationState.kiosk && alerts.isNotEmpty()) {
                AlertBanner(alerts = alerts, onInspect = { nav.navigate(Destination.Settings.name) })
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
                OnAirScreen(
                    vm = vm,
                    rmsLevel = container.player.rmsLevel,
                    personas = personas,
                    btSpeakerName = telemetry.device.btSpeakerName,
                    pregenTriggerRatio = settings.formatClock.pregenTriggerRatio,
                    oledBurnInProtection = settings.oledBurnInProtection,
                    pendingShoutouts = pendingShoutouts.size,
                    onOpenSpotify = { ConsoleActions.openSpotify(context) },
                )
            }
            composable(Destination.Playlists.name) {
                PlaylistsScreen(
                    spotify = container.spotifyApi,
                    spotifyConnected = spotifyConnected,
                    authGeneration = spotifyAuthGen,
                    personas = personas,
                    onConnectSpotify = { connectSpotify(null, true) },
                    onPlayPlaylist = { pl -> scope.launch { ConsoleActions.playPlaylistOrLaunch(context, container, pl) } },
                    onPlayTracks = { tracks -> scope.launch { ConsoleActions.playTracksOrLaunch(context, container, tracks) } },
                    onDedicateTrack = { tr -> scope.launch { ConsoleActions.dedicateTrack(container, tr) } },
                    onAssign = { p, pl ->
                        scope.launch { container.personaRepo.upsert(p.copy(assignedPlaylistUri = pl.uri, assignedPlaylistName = pl.name)) }
                    },
                )
            }
            composable(Destination.Studio.name) {
                StudioScreen(
                    personas = personas,
                    assetCounts = assetCounts,
                    building = building,
                    buildProgress = buildProgress,
                    onBuildMissing = {
                        building = true
                        scope.launch(Dispatchers.Default) {
                            assetCounts =
                                container.assetFactory.buildMissing(
                                    onProgress = { label, done, total -> buildProgress = label to (done.toFloat() / total) },
                                    isCancelled = { !building },
                                )
                            building = false
                        }
                    },
                    onCancelBuild = { building = false },
                    onRegenerate = { script ->
                        scope.launch(Dispatchers.Default) {
                            container.assetFactory.regenerate(script)
                            assetCounts = container.assetFactory.counts()
                        }
                    },
                    onPreviewScript = { script ->
                        scope.launch { ConsoleActions.playWavFile(container, ConsoleActions.assetFile(context, script)) }
                    },
                    onAudition = { persona ->
                        if (!auditioning) {
                            auditioning = true
                            auditionResult = "Writing ${persona.name}'s script…"
                            scope.launch {
                                auditionResult =
                                    ConsoleActions.auditionPersona(container, persona, settings) { status ->
                                        auditionResult = status
                                    }
                                auditioning = false
                            }
                        }
                    },
                    onSavePersona = { p -> scope.launch { container.personaRepo.upsert(p) } },
                    onDeletePersona = { p -> scope.launch { container.personaRepo.delete(p) } },
                    auditioning = auditioning,
                    auditionResult = auditionResult,
                )
            }
            composable(Destination.Transcripts.name) {
                TranscriptsScreen(
                    entries = transcripts,
                    debugLogs = debugLogs,
                    onReplay = { entry ->
                        entry.audioFilePath?.let { path -> scope.launch { ConsoleActions.playWavFile(container, File(path)) } }
                    },
                    onShareLogs = { ConsoleActions.shareDiagnostics(context, container) },
                )
            }
            composable(Destination.Settings.name) {
                TelemetrySettingsScreen(
                    device = telemetry.device,
                    llm = telemetry.llm,
                    tts = telemetry.tts,
                    dsp = telemetry.dsp,
                    spotifyPoll = telemetry.spotifyPoll,
                    nowEpochMs = container.clock.epochMillis(),
                    slaPercent = telemetry.preGenSlaPercent,
                    offlineFallbacks = telemetry.offlineFallbacks,
                    keyMetrics = telemetry.keyMetrics,
                    verifyResults = verifyResults,
                    settings = settings,
                    geminiKeys = geminiKeys,
                    spotifyClientId = spotifyClientId,
                    spotifyConnected = spotifyConnected,
                    spotifyUserName = spotifyUserName,
                    spotifyAuthError = spotifyAuthError,
                    onVerifyKeys = {
                        container.refreshKeys()
                        scope.launch { verifyResults = container.verifyGeminiKeys() }
                    },
                    onAddGeminiKey = {
                        container.secureStorage.addGeminiApiKey(it)
                        container.refreshKeys()
                        geminiKeys = container.secureStorage.geminiApiKeys()
                    },
                    onRemoveGeminiKey = {
                        container.secureStorage.removeGeminiApiKey(it)
                        container.refreshKeys()
                        geminiKeys = container.secureStorage.geminiApiKeys()
                    },
                    onSaveSpotifyClientId = saveSpotifyClientId,
                    onConnectSpotify = { inlineClientId, preferApp -> connectSpotify(inlineClientId, preferApp) },
                    onDisconnectSpotify = {
                        container.spotifyAuth.disconnect()
                        spotifyUserName = null
                    },
                    onRequestBatteryExemption = { ConsoleActions.requestBatteryExemption(context) },
                    onOpenAppSettings = { ConsoleActions.openAppDetails(context) },
                    onUpdateSettings = container.settingsRepo::update,
                    onModelsChanged = container::refreshKeys,
                    onExport = container.settingsRepo::exportJson,
                    onImport = container.settingsRepo::importJson,
                    onShareDiagnostics = { ConsoleActions.shareDiagnostics(context, container) },
                    onClearCache = {
                        scope.launch {
                            withContext(Dispatchers.IO) { File(context.cacheDir, "breaks").deleteRecursively() }
                            container.deviceProbe.poll()
                            container.telemetry.updateDevice(container.deviceProbe.health.value)
                        }
                    },
                )
            }
        }
    }
}
