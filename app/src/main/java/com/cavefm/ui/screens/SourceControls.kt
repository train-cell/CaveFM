package com.cavefm.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.FavoriteSource
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.MusicSourceType
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.components.CaveChip
import com.cavefm.ui.theme.BroadcastCrimson
import com.cavefm.ui.theme.GlacialCyan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun SourceControls(
    container: AppContainer,
    settings: StationSettings,
) {
    val ctx = LocalContext.current
    val radio = container.radio
    val scope = rememberCoroutineScope()
    val type = MusicSourceType.entries.find { it.name == settings.musicSource } ?: MusicSourceType.SPOTIFY
    var feedback by remember(type) { mutableStateOf("") }
    var url by remember(settings.icyStreamUrl) { mutableStateOf(settings.icyStreamUrl) }
    val folder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                scope.launch {
                    feedback = "Reading folder…"
                    feedback =
                        runCatching {
                            val track =
                                withContext(Dispatchers.IO) {
                                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    radio.localFolderSource.selectFolder(uri.toString(), settings.allowSourceMetadataToAi)
                                    radio.localFolderSource.state()
                                }
                            radio.selectMusicSource(MusicSourceType.LOCAL_FOLDER)
                            track?.name ?: "No playable files in this folder"
                        }.getOrDefault("Cannot open folder")
                }
            }
        }
    if (type == MusicSourceType.SPOTIFY)return
    CaveCard {
        Text(type.name.replace('_', ' '), color = GlacialCyan)
        // NEW-06: favorite sources — save, rename, remove, restore previous.
        val favorites = settings.favoriteSources
        if (favorites.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                favorites.forEach { fav ->
                    CaveChip(
                        fav.name,
                        settings.musicSource == fav.type && (fav.uri.isBlank() || fav.uri == container.radio.localFolderSource.treeUri()),
                    ) {
                        container.settingsRepo.update { it.copy(musicSource = fav.type) }
                        if (fav.uri.isNotBlank()) {
                            radio.localFolderSource.selectFolder(fav.uri, settings.allowSourceMetadataToAi)
                        }
                        radio.selectMusicSource(MusicSourceType.entries.find { it.name == fav.type } ?: MusicSourceType.SPOTIFY)
                    }
                }
            }
        }
        TextButton(onClick = {
            container.settingsRepo.update {
                it.copy(favoriteSources = (it.favoriteSources + FavoriteSource(type.name.replace('_', ' '), type.name)).takeLast(6))
            }
        }) { Text("Αποθήκευση «${type.name}» ως αγαπημένη") }
        when (type) {
            MusicSourceType.LOCAL_FOLDER -> {
                Button(onClick = { folder.launch(null) }) { Text("Choose music folder") }
                TextButton(onClick = radio.transport::next) { Text("Next track") }
            }
            MusicSourceType.MEDIA_SESSION -> {
                Text("Use the active player’s track changes. No notification text is read.")
                Button(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                ) { Text("Notification access") }
            }
            MusicSourceType.ICY_STREAM -> {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("HTTPS stream URL") }, singleLine = true)
                CaveChip(
                    "Εφεδρικό φάκελο: ${if (settings.icyFallbackEnabled) "ON" else "OFF"}",
                    settings.icyFallbackEnabled,
                ) { container.settingsRepo.update { it.copy(icyFallbackEnabled = !it.icyFallbackEnabled) } }
                if (radio.transport.icyFallbackActive()) {
                    TextButton(onClick = radio.transport::returnToStream) { Text("Επιστροφή στο stream") }
                }
                Button(
                    enabled =
                        url.startsWith("https://") &&
                            android.net.Uri
                                .parse(url)
                                .host != null,
                    onClick = {
                        container.settingsRepo.update { it.copy(icyStreamUrl = url.trim()) }
                        radio.selectMusicSource(type)
                    },
                ) { Text("Apply stream") }
            }
            else -> Text("One minute · Static, Vex & Echo")
        }
        if (feedback.isNotBlank())Text(feedback)
        // FIX-17: live source problem with its repair action, no tab switch needed.
        val problem by radio.transport.problemState.collectAsStateWithLifecycle()
        problem?.let { p ->
            Text(p.message, color = BroadcastCrimson)
            if (p.canRefolder) Button(onClick = { folder.launch(null) }) { Text("Choose folder again") }
        }
    }
}
