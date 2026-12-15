package com.cavefm.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import com.cavefm.di.AppContainer
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable internal fun Soundboard(graph: AppContainer) {
    val ctx = LocalContext.current
    val board = graph.storage.customAudioImporter
    val scope = rememberCoroutineScope()
    var label by rememberSaveable { mutableStateOf("") }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(board) { files = withContext(Dispatchers.IO) { board.listClips() } }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    busy = true
                    try {
                        val result =
                            withContext(Dispatchers.IO) {
                                val bytes = com.cavefm.features.readAudioDocument(ctx, uri)
                                val name = label.take(48) + "_" + graph.clock.epochMillis()
                                board.importWav(name, "audio/wav", bytes, ctx.filesDir.usableSpace / 1048576)
                            }
                        message = if (result.ok)"Saved · %.1f s".format(result.durationSec) else result.error.orEmpty()
                        files = withContext(Dispatchers.IO) { board.listClips() }
                    } catch (
                        e: kotlinx.coroutines.CancellationException,
                    ) {
                        throw e
                    } catch (
                        _: Exception,
                    ) {
                        message = "Could not read clip. Use PCM16 WAV or MP3 up to 30 seconds and 8 MiB."
                    } finally {
                        busy = false
                    }
                }
            }
        }
    CaveCard {
        Text("Soundboard", fontWeight = FontWeight.Bold)
        OutlinedTextField(label, { label = it.take(48) }, label = { Text("Clip name") }, singleLine = true)
        Button(enabled = !busy && label.isNotBlank(), onClick = {
            picker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/mpeg"))
        }) { Text("Import WAV or MP3 · 30 s") }
        Text(message, color = TextMuted)
        files.forEach { file ->
            OutlinedButton(enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    try {
                        val res = withContext(Dispatchers.Default) { board.playClip(file, graph.priorityGate) }
                        message = if (res.success)"Played" else res.rejectedReason.orEmpty()
                    } finally {
                        busy = false
                    }
                }
            }) { Text("▶  " + file.nameWithoutExtension.substringBeforeLast('_')) }
        }
    }
}
