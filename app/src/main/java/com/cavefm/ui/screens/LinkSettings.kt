package com.cavefm.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.StationSettings
import com.cavefm.remote.SimpleQrMatrix
import com.cavefm.ui.components.CaveCard
import com.cavefm.ui.theme.GlacialCyan
import kotlinx.coroutines.delay

@Composable internal fun LinkSettings(
    graph: AppContainer,
    s: StationSettings,
) {
    val bridge = graph.bridges
    val ip by bridge.address.collectAsStateWithLifecycle()
    val ready by bridge.remoteReady.collectAsStateWithLifecycle()
    val monitoring by bridge.metricsReady.collectAsStateWithLifecycle()
    val vault = graph.secureStorage
    if (s.couchRemoteEnabled || s.lanMetricsEnabled) {
        CaveCard {
            Text("Private Wi-Fi · HTTP", color = GlacialCyan)
            Text("Use only on a trusted network. Traffic and tokens are unencrypted.")
            if (ip == null)Text("Waiting for private Wi-Fi")
            if (s.lanMetricsEnabled) {
                Text(if (monitoring)"http://$ip:10880/metrics" else "Metrics offline")
                if (monitoring)TokenControls("Metrics", graph, true)
            }
            if (s.couchRemoteEnabled) {
                var link by remember(ip, ready) { mutableStateOf("") }
                if (ready) {
                    CallReview(graph)
                    Button(onClick = {
                        val pair = graph.couchRemoteServer.issuePairingToken()
                        link = "http://$ip:10881/#${pair.token}"
                    }) { Text("Pair remote · 30 min") }
                    if (link.isNotEmpty()) {
                        val qr = remember(link) { SimpleQrMatrix.encode(link) }
                        LaunchedEffect(link) {
                            delay(1800000)
                            link = ""
                        }
                        Canvas(Modifier.size(230.dp).semantics { contentDescription = "Remote pairing QR" }) {
                            drawRect(Color.White)
                            val step = kotlin.math.floor(size.minDimension / (qr.size + 8))
                            val margin = (size.minDimension - step * qr.size) / 2
                            qr.forEachIndexed { r, row ->
                                row.forEachIndexed { c, cell ->
                                    if (cell)drawRect(Color.Black, Offset(margin + c * step, margin + r * step), Size(step, step))
                                }
                            }
                        }
                        SelectionContainer { Text(link, fontFamily = FontFamily.Monospace) }
                    }
                    TextButton(onClick = {
                        graph.couchRemoteServer.revokeAllTokens()
                        link = ""
                    }) { Text("Revoke all remotes") }
                    // NEW-15: Separate text-only guest token pairing & revoke, only when enabled.
                    if (s.guestDedicationsEnabled) {
                        var guestLink by remember(ip, ready) { mutableStateOf("") }
                        Row {
                            Button(onClick = {
                                val pair = graph.couchRemoteServer.issueGuestToken()
                                guestLink = "http://$ip:10881/#${pair.token}"
                            }) { Text(stationCopy("Ζεύξη επισκέπτη (κείμενο)", "Pair guest (text-only)")) }
                            TextButton(onClick = {
                                graph.couchRemoteServer.revokeGuestTokens()
                                guestLink = ""
                            }) { Text(stationCopy("Ανάκληση επισκεπτών", "Revoke guests")) }
                        }
                        if (guestLink.isNotEmpty()) {
                            val gqr = remember(guestLink) { SimpleQrMatrix.encode(guestLink) }
                            Canvas(Modifier.size(190.dp).semantics { contentDescription = "Guest pairing QR" }) {
                                drawRect(Color.White)
                                val step = kotlin.math.floor(size.minDimension / (gqr.size + 8))
                                val margin = (size.minDimension - step * gqr.size) / 2
                                gqr.forEachIndexed { r, row ->
                                    row.forEachIndexed { c, cell ->
                                        if (cell) drawRect(Color.Black, Offset(margin + c * step, margin + r * step), Size(step, step))
                                    }
                                }
                            }
                            SelectionContainer { Text(guestLink, fontFamily = FontFamily.Monospace) }
                        }
                    }
                } else {
                    Text("Remote offline")
                }
            }
        }
    }
    if (s.automationEnabled)CaveCard { TokenControls("Automation", graph, false) }
    if (s.localLanAi.enabled || s.webhookEnabled) {
        CaveCard {
            if (s.localLanAi.enabled) {
                SecretField("Local AI token", vault.localLanApiToken) {
                    vault.localLanApiToken = it
                    graph.syncRedactorSecrets()
                }
            }
            if (s.webhookEnabled) {
                SecretField("Webhook HTTPS URL", vault.webhookUrl, true) {
                    vault.webhookUrl = it
                    graph.syncRedactorSecrets()
                }
                SecretField("Webhook bearer", vault.webhookBearerToken) {
                    vault.webhookBearerToken = it
                    graph.syncRedactorSecrets()
                }
            }
        }
    }
}

@Composable private fun TokenControls(
    label: String,
    graph: AppContainer,
    metrics: Boolean,
) {
    var show by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(if (metrics)graph.secureStorage.lanMetricsToken else graph.secureStorage.automationToken) }
    if (show)SelectionContainer { Text(token, fontFamily = FontFamily.Monospace) }
    Row {
        if (token.isNotBlank())TextButton(onClick = { show = !show }) { Text(if (show)"Hide" else "Reveal") }
        TextButton(onClick = {
            graph.bridges.rotateToken(metrics)
            token = if (metrics)graph.secureStorage.lanMetricsToken else graph.secureStorage.automationToken
            show = false
        }) { Text(if (token.isBlank())"Create $label token" else "Rotate $label token") }
    }
}

@Composable private fun SecretField(
    label: String,
    saved: String,
    https: Boolean = false,
    save: (String) -> Unit,
) {
    var text by remember(saved) { mutableStateOf("") }
    var exists by remember { mutableStateOf(saved.isNotEmpty()) }
    val valid =
        !https ||
            runCatching {
                val u = java.net.URI(text)
                u.scheme == "https" && u.host != null && u.userInfo == null
            }.getOrDefault(false)
    OutlinedTextField(
        text,
        { text = it.trim() },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        isError =
            text.isNotBlank() && !valid,
    )
    Row {
        TextButton(onClick = {
            save(text)
            exists = true
            text = ""
        }, enabled = text.isNotBlank() && valid) { Text(if (exists)"Replace" else "Save") }
        if (exists) {
            TextButton(onClick = {
                save("")
                exists = false
                text = ""
            }) { Text("Clear saved value") }
        }
    }
}
