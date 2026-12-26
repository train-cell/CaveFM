package com.cavefm.remote

import com.cavefm.core.TimeProvider
import kotlinx.serialization.Serializable
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class RemoteStatusSnapshot(
    val trackTitle: String,
    val trackArtist: String,
    val activeDj: String,
    val albumArtUrl: String?,
    val mode: String,
    val djs: List<String> = emptyList(),
    val guestEnabled: Boolean = false,
)

data class PairingToken(
    val token: String,
    val expiresAtMs: Long,
    val isGuest: Boolean = false,
)

/** FIX-21: Honest structured command result distinguishing received/queued/aired/rejected. */
data class RemoteCommandResult(
    val ok: Boolean,
    val status: String,
    val reason: String? = null,
    val shoutoutId: Long? = null,
    val requestId: String? = null,
) {
    fun httpStatus(): String =
        if (ok) {
            "200 OK"
        } else {
            when (reason) {
                "storage" -> "503 Service Unavailable"
                "quiet", "demo", "stopped", "output_lost", "unavailable" -> "409 Conflict"
                else -> "400 Bad Request"
            }
        }
}

/**
 * Opt-in LAN Couch Remote Pad server (`FEA-02`, FIX-21, NEW-15). Strictly OFF by default.
 * Separates operator pairing tokens from text-only guest tokens.
 */
class CouchRemoteServer(
    private val bindAddress: String = "127.0.0.1",
    private val port: Int = DEFAULT_PORT,
    clock: TimeProvider,
    maxRequestsPerMin: Int = 30,
    private val maxBodyBytes: Int = 65_536,
    private val nowPlayingProvider: () -> RemoteStatusSnapshot,
    private val commandHandler: (action: String, payload: String, requestId: String?) -> RemoteCommandResult,
    private val shoutoutStatusProvider: ((Long) -> String)? = null,
    private val guestSubmitHandler: ((String, String, String, Boolean, String?) -> RemoteCommandResult)? = null,
    private val guestStatusProvider: ((String) -> String)? = null,
    onGuestRevoked: ((String) -> Unit)? = null,
) {
    constructor(
        bindAddress: String = "127.0.0.1",
        port: Int = DEFAULT_PORT,
        clock: TimeProvider,
        maxRequestsPerMin: Int = 30,
        maxBodyBytes: Int = 65_536,
        nowPlayingProvider: () -> RemoteStatusSnapshot,
        commandHandler: (action: String, payload: String) -> String?,
        guestHandler: ((String) -> Boolean)? = null,
    ) : this(
        bindAddress,
        port,
        clock,
        maxRequestsPerMin,
        maxBodyBytes,
        nowPlayingProvider,
        { act, body, reqId ->
            val raw = commandHandler(act, body)
            when {
                raw == null -> RemoteCommandResult(false, "rejected", "rejected", requestId = reqId)
                raw.startsWith("rejected:") -> RemoteCommandResult(false, "rejected", raw.removePrefix("rejected:"), requestId = reqId)
                raw.startsWith("queued:") ->
                    RemoteCommandResult(true, "queued", shoutoutId = raw.removePrefix("queued:").toLongOrNull(), requestId = reqId)
                else -> RemoteCommandResult(true, raw, requestId = reqId)
            }
        },
        guestSubmitHandler =
            guestHandler?.let { fn ->
                { _, _, msg, _, reqId ->
                    val ok = fn(msg)
                    RemoteCommandResult(ok, if (ok) "pending_review" else "rejected", if (ok) null else "disabled", requestId = reqId)
                }
            },
    )

    private val running = AtomicBoolean(false)
    private val tokenStore = RemoteTokenStore(clock, maxRequestsPerMin, onGuestRevoked)
    val inbox = VoiceInbox()

    @Volatile private var serverSocket: ServerSocket? = null

    @Volatile private var acceptThread: Thread? = null

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: -1

    fun issuePairingToken(ttlMs: Long = 30 * 60_000L): PairingToken = tokenStore.issue(ttlMs, isGuest = false)

    fun issueGuestToken(ttlMs: Long = 60 * 60_000L): PairingToken = tokenStore.issue(ttlMs, isGuest = true)

    fun revokeGuestTokens() = tokenStore.revokeGuests()

    fun revokeAllTokens() {
        tokenStore.revokeAll()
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
            val rawTarget = first.getOrNull(1).orEmpty()
            val path = rawTarget.substringBefore('?')
            val query = rawTarget.substringAfter('?', "")
            val headers =
                lines
                    .drop(1)
                    .mapNotNull { l ->
                        val idx = l.indexOf(':')
                        if (idx > 0) l.substring(0, idx).trim().lowercase() to l.substring(idx + 1).trim() else null
                    }.toMap()
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val voice = method == "POST" && path == "/api/voice"
            val cap = if (voice) VoiceInbox.MAX_BYTES else maxBodyBytes
            if (contentLength !in 0..cap) {
                writeResponse(s, "413 Payload Too Large", "text/plain", "Payload too large")
                return
            }
            if (path == "/" && method == "GET") {
                writeResponse(s, "200 OK", "text/html; charset=utf-8", RemotePad.html)
                return
            }
            val tokenStr = headers["x-cavefm-token"].orEmpty()
            val token = tokenStore.match(tokenStr)
            if (token == null) {
                writeResponse(s, "401 Unauthorized", "text/plain", "Unauthorized")
                return
            }
            if (!tokenStore.allowRate(tokenStr)) {
                writeResponse(s, "429 Too Many Requests", "text/plain", "Rate limit exceeded")
                return
            }
            if (token.isGuest && path !in setOf("/api/status", "/api/guest", "/api/guest/status")) {
                writeResponse(s, "403 Forbidden", "application/json", """{"ok":false,"status":"rejected","reason":"guest_only"}""")
                return
            }
            val body = readBody(input, contentLength, voice, tokenStr, headers, s) ?: return
            val reqId = headers["x-cavefm-request-id"]?.take(64)?.takeIf { it.isNotBlank() }

            if (method == "POST" && path == "/api/guest") {
                val msg = body.take(240).trim()
                val sender = headers["x-cavefm-sender"]?.take(40)?.trim().orEmpty()
                val allowAi = headers["x-cavefm-ai-consent"] == "true"
                val res =
                    if (msg.isBlank()) {
                        RemoteCommandResult(false, "rejected", "empty", requestId = reqId)
                    } else {
                        guestSubmitHandler?.invoke(tokenStr, sender, msg, allowAi, reqId)
                            ?: RemoteCommandResult(false, "rejected", "disabled", requestId = reqId)
                    }
                writeResult(s, res)
                return
            }
            if (method == "GET" && path == "/api/guest/status") {
                writeResponse(s, "200 OK", "application/json; charset=utf-8", guestStatusProvider?.invoke(tokenStr) ?: """{"items":[]}""")
                return
            }
            if (token.isGuest && path != "/api/status") {
                writeResponse(s, "403 Forbidden", "application/json", """{"ok":false,"status":"rejected","reason":"guest_only"}""")
                return
            }
            routeOperator(s, method, path, query, body, reqId, token.isGuest)
        }
    }

    private fun routeOperator(
        s: Socket,
        method: String,
        path: String,
        query: String,
        body: String,
        reqId: String?,
        isGuest: Boolean,
    ) {
        when {
            method == "GET" && path == "/api/status" ->
                writeResponse(s, "200 OK", "application/json; charset=utf-8", RemoteHttpCodec.encodeStatus(nowPlayingProvider(), isGuest))
            method == "GET" && path == "/api/shoutout-status" -> {
                val id = query.substringAfter("id=", "").substringBefore('&').toLongOrNull()
                val st = if (id != null) shoutoutStatusProvider?.invoke(id) ?: "unknown" else "invalid"
                writeResponse(s, "200 OK", "application/json", """{"id":${id ?: -1},"status":"$st"}""")
            }
            method == "POST" && (path == "/api/shoutout" || path == "/api/command" || path == "/api/dj") ->
                writeResult(s, commandHandler(path.removePrefix("/api/"), body, reqId))
            else -> writeResponse(s, "404 Not Found", "text/plain", "Not Found")
        }
    }

    private fun readBody(
        input: BufferedInputStream,
        contentLength: Int,
        voice: Boolean,
        tokenStr: String,
        headers: Map<String, String>,
        s: Socket,
    ): String? {
        if (contentLength <= 0) return ""
        val buf = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val n = input.read(buf, read, contentLength - read)
            if (n < 0) return null
            read += n
        }
        if (voice) {
            val tok = tokenStore.match(tokenStr)
            val accepted = tok != null && !tok.isGuest && inbox.offer(buf, headers["x-cavefm-consent"] == "gemini-and-playback")
            writeResponse(s, if (accepted) "200 OK" else "400 Bad Request", "application/json", """{"ok":$accepted}""")
            return null
        }
        return String(buf, 0, read, Charsets.UTF_8)
    }

    private fun writeResult(
        s: Socket,
        res: RemoteCommandResult,
    ) = RemoteHttpCodec.writeResult(s, res)

    private fun readHeaders(input: BufferedInputStream): String? = RemoteHttpCodec.readHeaders(input)

    private fun writeResponse(
        socket: Socket,
        status: String,
        contentType: String,
        body: String,
    ) = RemoteHttpCodec.writeResponse(socket, status, contentType, body)

    companion object {
        const val DEFAULT_PORT = 10_881
    }
}
