package com.cavefm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cavefm.di.AppContainer
import com.cavefm.service.CaveFmService
import com.cavefm.ui.navigation.CaveFmNavHost
import com.cavefm.ui.theme.CaveFmTheme
import com.cavefm.ui.viewmodel.StationViewModel
import kotlinx.coroutines.launch

/**
 * Single-activity Compose host. Handles the Spotify PKCE redirect
 * (`cavefm://spotify-callback?code=...`) and hosts the five-screen console.
 */
class MainActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as CaveFmApp).container
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestRuntimePermissions()
        handleSpotifyRedirect(intent)
        setContent {
            CaveFmTheme {
                val vm =
                    viewModel<StationViewModel>(
                        factory =
                            viewModelFactory {
                                initializer {
                                    val graph =
                                        (this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as CaveFmApp)
                                            .container
                                    val app = this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
                                    StationViewModel(
                                        director = graph.director,
                                        settingsRepo = graph.settingsRepo,
                                        shoutouts = graph.shoutoutSource,
                                        clock = graph.clock,
                                        control = graph.radio.transport::control,
                                        dispatch = { cmd, value -> CaveFmService.dispatch(app, cmd, value) },
                                    )
                                }
                            },
                    )
                val settings by container.settingsRepo.settings.collectAsStateWithLifecycle()
                val language = settings.appLanguage
                val localized =
                    androidx.compose.runtime.remember(language, androidx.compose.ui.platform.LocalConfiguration.current) {
                        if (language !in
                            setOf("el", "en")
                        ) {
                            resources
                        } else {
                            createConfigurationContext(
                                android.content.res.Configuration(resources.configuration).apply {
                                    setLocale(java.util.Locale.forLanguageTag(language))
                                },
                            ).resources
                        }
                    }
                CompositionLocalProvider(LocalResources provides localized) { CaveFmNavHost(container = container, vm = vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSpotifyRedirect(intent)
    }

    private fun handleSpotifyRedirect(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "cavefm" || data.host != "spotify-callback") return
        val error = data.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            container.logger.w("Spotify OAuth error callback: $error")
            return
        }
        val returnedState = data.getQueryParameter("state")
        if (!container.spotifyAuth.verifyState(returnedState)) {
            container.logger.w("Spotify OAuth state mismatch; ignoring callback")
            return
        }
        val code = data.getQueryParameter("code") ?: return
        container.appScope.launch {
            if (container.spotifyAuth.exchangeCode(code)) {
                container.syncRedactorSecrets()
                container.logger.i("Spotify OAuth token exchange succeeded")
            } else {
                container.logger.w("Spotify OAuth token exchange failed: ${container.spotifyAuth.lastError.value}")
            }
        }
    }

    /** Immersive kiosk flags driven by the ViewModel state. */
    fun setKioskImmersive(kiosk: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (kiosk) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun requestRuntimePermissions() {
        val needed =
            buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
            }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }
}
