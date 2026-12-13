package com.cavefm.ui.screens

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.brain.permitsCloud
import com.cavefm.di.AppContainer
import com.cavefm.remote.CallInResult
import com.cavefm.remote.VoiceCallInProcessor
import com.cavefm.remote.replyToNote
import com.cavefm.ui.theme.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun CallReview(graph: AppContainer) {
    val inbox = graph.couchRemoteServer.inbox
    val note by inbox.item.collectAsStateWithLifecycle()
    val settings by graph.settingsRepo.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val dir = LocalContext.current.cacheDir
    var result by remember { mutableStateOf<CallInResult?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val reply = result
    if (reply != null) {
        LaunchedEffect(reply) {
            delay(300000)
            result = null
        }
        Text(reply.transcript)
        Button(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                try {
                    val res = withContext(Dispatchers.Default) { graph.priorityGate.playPreview(reply.combinedSamples, reply.sampleRate) }
                    status = if (res.success)"Played" else "Output busy"
                    if (res.success)result = null
                } finally {
                    busy = false
                }
            }
        }) { Text("Play caller and reply") }
        TextButton(onClick = { result = null }) { Text("Delete reply") }
    } else if (!busy) {
        note?.let { n ->
            Text("Voice note · %.1f s · expires in 5 minutes".format(n.seconds))
            Text("Listener consent received. Sends this recording to Gemini. Playback requires a second approval.", color = TextMuted)
            Button(enabled = settings.localLanAi.permitsCloud, onClick = {
                val raw = inbox.take(n) ?: return@Button
                scope.launch {
                    busy = true
                    status = "Preparing reply…"
                    try {
                        val outcome =
                            withContext(Dispatchers.Default) {
                                VoiceCallInProcessor(dir, { graph.replyToNote(it) }).process(raw, true)
                            }
                        result = outcome.takeIf { it.ok }
                        status = if (outcome.ok)"" else "Reply unavailable. Check station, provider and voice settings."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Approve Gemini processing") }
            TextButton(onClick = { inbox.take(n) }) { Text("Discard recording") }
        }
    }
    if (status.isNotBlank())Text(status)
}
