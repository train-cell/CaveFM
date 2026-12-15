package com.cavefm.remote

import com.cavefm.core.TimeProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class RemoteStatusSnapshot(
    val trackTitle: String,
    val trackArtist: String,
    val activeDj: String,
    val albumArtUrl: String?,
    val mode: String,
    val djs: List<String> = emptyList(),
)

data class PairingToken(
    val token: String,
    val expiresAtMs: Long,
)

/**
 * Opt-in LAN Couch Remote Pad server (`FEA-02`). Strictly OFF by default.
 * Uses temporary revocable pairing tokens (independent from Prometheus metrics),
 * strict payload size caps, per-client rate limiting, and dispatches all actions
 * through the station's single command handler.
 */
class CouchRemoteServer(
    private val bindAddress: String = "127.0.0.1",
    private val port: Int = DEFAULT_PORT,
    private val clock: TimeProvider,
    private val maxRequestsPerMin: Int = 30,
    private val maxBodyBytes: Int = 65_536,
    private val nowPlayingProvider: () -> RemoteStatusSnapshot,
    private val commandHandler: (action: String, payload: String) -> Boolean,
) {
    private val running = AtomicBoolean(false)
    private val lock = Any()
    private val tokens = mutableListOf<PairingToken>()
    private val rateWindows = mutableMapOf<String, ArrayDeque<Long>>()
    val inbox = VoiceInbox()

    @Volatile private var serverSocket: ServerSocket? = null

    @Volatile private var acceptThread: Thread? = null

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: -1

    fun issuePairingToken(ttlMs: Long = 30 * 60_000L): PairingToken =
        synchronized(lock) {
            tokens.removeAll { it.expiresAtMs <= clock.epochMillis() }
            if (tokens.size >= 8)tokens.removeAt(0)
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val tok = bytes.joinToString("") { "%02x".format(it) }
            val entry = PairingToken(tok, clock.epochMillis() + ttlMs)
            tokens += entry
            entry
        }

    fun revokeAllTokens() =
        synchronized(lock) {
            tokens.clear()
            rateWindows.clear()
            inbox.clear()
        }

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
            }, "CaveFM-CouchRemote").apply {
                isDaemon = true
                start()
            }
    }

    @Synchronized fun stop() {
        running.set(false)
        revokeAllTokens()
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptThread?.join(500) }
        acceptThread = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 3_000
            val input = BufferedInputStream(s.getInputStream())
            val headerBlock = readHeaders(input) ?: return
            val lines = headerBlock.split("\r\n")
            val first = lines.firstOrNull().orEmpty().split(' ')
            val method = first.getOrNull(0).orEmpty()
            val path = first.getOrNull(1).orEmpty().substringBefore('?')
            val headers =
                lines
                    .drop(1)
                    .mapNotNull { l ->
                        val idx = l.indexOf(':')
                        if (idx > 0) l.substring(0, idx).trim().lowercase() to l.substring(idx + 1).trim() else null
                    }.toMap()
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val voice = method == "POST" && path == "/api/voice"
            val cap = if (voice)VoiceInbox.MAX_BYTES else maxBodyBytes
            if (contentLength !in 0..cap) {
                writeResponse(s, "413 Payload Too Large", "text/plain", "Payload too large")
                return
            }
            if (path == "/" && method == "GET") {
                writeResponse(s, "200 OK", "text/html; charset=utf-8", remotePadHtml())
                return
            }
            val token = headers["x-cavefm-token"].orEmpty()
            if (!isTokenValid(token)) {
                writeResponse(s, "401 Unauthorized", "text/plain", "Unauthorized")
                return
            }
            if (!allowRate(token)) {
                writeResponse(s, "429 Too Many Requests", "text/plain", "Rate limit exceeded")
                return
            }
            val body =
                if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(buf, read, contentLength - read)
                        if (n < 0) return
                        read += n
                    }
                    if (voice) {
                        val accepted =
                            synchronized(lock) {
                                isTokenValid(token) &&
                                    inbox.offer(buf, headers["x-cavefm-consent"] == "gemini-and-playback")
                            }
                        writeResponse(s, if (accepted)"200 OK" else "400 Bad Request", "application/json", """{"ok":$accepted}""")
                        return
                    }
                    String(buf, 0, read, Charsets.UTF_8)
                } else {
                    ""
                }
            if (!isTokenValid(token))return
            when {
                method == "GET" && path == "/api/status" -> {
                    val st = nowPlayingProvider()
                    val json =
                        Json.encodeToString(
                            buildJsonObject {
                                put("trackTitle", st.trackTitle)
                                put("trackArtist", st.trackArtist)
                                put("activeDj", st.activeDj)
                                put("albumArtUrl", st.albumArtUrl ?: "")
                                put("mode", st.mode)
                                put(
                                    "djs",
                                    kotlinx.serialization.json.JsonArray(st.djs.map { kotlinx.serialization.json.JsonPrimitive(it) }),
                                )
                            },
                        )
                    writeResponse(s, "200 OK", "application/json; charset=utf-8", json)
                }
                method == "POST" && (path == "/api/shoutout" || path == "/api/command" || path == "/api/dj") -> {
                    val ok = commandHandler(path.removePrefix("/api/"), body)
                    writeResponse(s, if (ok) "200 OK" else "400 Bad Request", "application/json", """{"ok":$ok}""")
                }
                else -> writeResponse(s, "404 Not Found", "text/plain", "Not Found")
            }
        }
    }

    private fun isTokenValid(candidate: String): Boolean =
        synchronized(lock) {
            if (candidate.isBlank()) return false
            val now = clock.epochMillis()
            tokens.removeAll { it.expiresAtMs <= now }
            tokens.any { MessageDigest.isEqual(it.token.toByteArray(), candidate.toByteArray()) }
        }

    private fun allowRate(token: String): Boolean =
        synchronized(lock) {
            val now = clock.epochMillis()
            rateWindows.keys.retainAll(tokens.map { it.token }.toSet())
            val rateWindow = rateWindows.getOrPut(token) { ArrayDeque() }
            while (rateWindow.isNotEmpty() && now - rateWindow.first() > 60_000L) rateWindow.removeFirst()
            if (rateWindow.size >= maxRequestsPerMin) return false
            rateWindow.addLast(now)
            true
        }

    private fun readHeaders(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = 0
        var count = 0
        while (count < 8192) {
            val b = input.read()
            if (b < 0) return null
            sb.append(b.toChar())
            count++
            if (b == '\n'.code && prev == '\r'.code && sb.endsWith("\r\n\r\n")) {
                return sb.toString().removeSuffix("\r\n\r\n")
            }
            prev = b
        }
        return null
    }

    private fun writeResponse(
        socket: Socket,
        status: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header =
            "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(header.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().write(bytes)
        socket.getOutputStream().flush()
    }

    private fun remotePadHtml() = RemotePad.html

    companion object {
        const val DEFAULT_PORT = 10_881
    }
}
