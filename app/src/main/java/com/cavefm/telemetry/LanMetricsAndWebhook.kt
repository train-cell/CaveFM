package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opt-in LAN Prometheus `/metrics` & `/healthz` HTTP server (`TEL-06`).
 * Strictly OFF by default. Requires valid Bearer token on every endpoint, binds
 * ONLY to the configured interface address, and closes its socket cleanly on stop.
 */
class LanMetricsServer(
    private val bindAddress: String = "127.0.0.1",
    private val port: Int = DEFAULT_PORT,
    private val tokenProvider: () -> String,
    private val metricsProvider: () -> String,
    private val healthProvider: () -> String,
) {
    private val running = AtomicBoolean(false)

    @Volatile private var serverSocket: ServerSocket? = null

    @Volatile private var acceptThread: Thread? = null

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: -1

    @Synchronized fun start(address: String = bindAddress) {
        if (running.get()) return
        val ss = ServerSocket(port, 8, InetAddress.getByName(address))
        running.set(true)
        serverSocket = ss
        acceptThread =
            Thread({
                while (running.get() && !ss.isClosed) {
                    val client =
                        try {
                            ss.accept()
                        } catch (_: Exception) {
                            break
                        }
                    runCatching { handleClient(client) }.onFailure { runCatching { client.close() } }
                }
            }, "CaveFM-LanMetrics").apply {
                isDaemon = true
                start()
            }
    }

    @Synchronized fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptThread?.join(500) }
        acceptThread = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 3_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().substringBefore('?')
            var authHeader = ""
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Authorization:", ignoreCase = true)) {
                    authHeader = line.substringAfter(':').trim()
                }
            }
            val expectedToken = tokenProvider().trim()
            val authorized =
                expectedToken.isNotBlank() &&
                    authHeader.startsWith("Bearer ") &&
                    constantTimeEquals(authHeader.removePrefix("Bearer ").trim(), expectedToken)
            val (status, contentType, body) =
                when {
                    method != "GET" -> Triple("405 Method Not Allowed", "text/plain", "Method Not Allowed")
                    !authorized -> Triple("401 Unauthorized", "text/plain", "Unauthorized")
                    path == "/metrics" -> Triple("200 OK", "text/plain; version=0.0.4; charset=utf-8", metricsProvider())
                    path == "/healthz" -> Triple("200 OK", "application/json; charset=utf-8", healthProvider())
                    else -> Triple("404 Not Found", "text/plain", "Not Found")
                }
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            val header =
                "HTTP/1.1 $status\r\n" +
                    "Content-Type: $contentType\r\n" +
                    "Content-Length: ${bodyBytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            s.getOutputStream().write(header.toByteArray(Charsets.US_ASCII))
            s.getOutputStream().write(bodyBytes)
            s.getOutputStream().flush()
        }
    }

    private fun constantTimeEquals(
        a: String,
        b: String,
    ): Boolean = MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        const val DEFAULT_PORT = 10_880
    }
}

/**
 * Opt-in Outbound-Only Health Heartbeat Webhook (`TEL-07`).
 * Strictly OFF by default. Sends redacted JSON every 5 minutes and once per
 * transition into a critical alert, requiring zero inbound ports.
 */
class OutboundHealthWebhook(
    http: OkHttpClient,
    private val clock: TimeProvider,
    private val redactor: SecretRedactor,
    private val urlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val intervalMs: Long = 5 * 60_000L,
    // FIX-14: the webhook body carries the same per-source state as /healthz.
    private val readinessProvider: () -> StationReadiness? = { null },
) {
    private val client: OkHttpClient =
        http
            .newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

    private var lastSentMs: Long = 0L
    private var lastCriticalKey: String? = null

    suspend fun tick(
        enabled: Boolean,
        snapshot: TelemetrySnapshot,
        settings: StationSettings,
        alerts: List<StationAlert>,
    ): Boolean {
        if (!enabled || settings.offlineStrict) return false
        val url = urlProvider().trim()
        if (url.isBlank()) return false
        val now = clock.epochMillis()
        val readiness = readinessProvider()
        val readinessFault =
            readiness
                ?.takeIf { it.status == ReadinessStatus.DEGRADED || it.status == ReadinessStatus.STOPPED }
                ?.let { "readiness:${it.status.name}:${it.cause.orEmpty()}" }
        val critical =
            (
                alerts
                    .filter {
                        it is StationAlert.ThermalCritical ||
                            it is StationAlert.SpotifyReauthRequired ||
                            it is StationAlert.BluetoothDisconnected ||
                            it is StationAlert.AllProvidersExhausted
                    }.map { it::class.simpleName.orEmpty() } + listOfNotNull(readinessFault)
            ).distinct()
                .sorted()
                .joinToString(",")
                .ifBlank { null }
        val enteredAlert = critical != null && critical != lastCriticalKey
        val recovered = critical == null && lastCriticalKey != null
        val periodicDue = lastSentMs == 0L || now - lastSentMs >= intervalMs
        if (!enteredAlert && !recovered && !periodicDue) {
            return false
        }
        val transition =
            when {
                enteredAlert -> "alert"
                recovered -> "recovered"
                else -> "heartbeat"
            }
        val payload =
            DiagnosticsExporter.redactedJson(
                snapshot = snapshot,
                settings = settings,
                redactor = redactor,
                readiness = readiness,
                alerts = alerts,
                transition = transition,
                timestampMs = now,
            )
        val ok =
            withContext(Dispatchers.IO) {
                runCatching {
                    val reqBuilder =
                        Request
                            .Builder()
                            .url(url)
                            .post(payload.toRequestBody("application/json".toMediaType()))
                    val tok = tokenProvider().trim()
                    if (tok.isNotBlank()) reqBuilder.header("Authorization", "Bearer $tok")
                    client.newCall(reqBuilder.build()).execute().use { it.isSuccessful }
                }.getOrDefault(false)
            }
        if (ok) {
            lastSentMs = now
            lastCriticalKey = critical
        }
        return ok
    }
}
