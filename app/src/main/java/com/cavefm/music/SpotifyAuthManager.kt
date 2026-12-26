package com.cavefm.music

import com.cavefm.core.SecureStorage
import com.cavefm.core.TimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** RFC 7636 PKCE helpers (Base64URL, no padding). */
object Pkce {
    private val urlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()

    fun newVerifier(): String {
        val bytes = ByteArray(64)
        SecureRandom().nextBytes(bytes)
        return urlEncoder.encodeToString(bytes)
    }

    fun challengeFrom(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return urlEncoder.encodeToString(digest)
    }
}

/**
 * OAuth2 Authorization Code + PKCE manager. Access tokens auto-refresh 60s
 * before expiry behind a Mutex so concurrent API calls never double-refresh.
 * No client secret is ever embedded (PKCE public client).
 */
class SpotifyAuthManager(
    private val http: OkHttpClient,
    private val storage: SecureStorage,
    private val clock: TimeProvider,
    private val tokenUrl: String = "https://accounts.spotify.com/api/token",
    private val authorizeUrl: String = "https://accounts.spotify.com/authorize",
    private val inAppAuthorizeUrl: String = "https://accounts.spotify.com/inapp-authorize",
    private val offlineStrict: () -> Boolean = { false },
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val _connected = MutableStateFlow(isConnected())
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val _reauthRequired = MutableStateFlow(false)
    val reauthRequired: StateFlow<Boolean> = _reauthRequired.asStateFlow()
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()
    private val _authGeneration = MutableStateFlow(0L)
    val authGeneration: StateFlow<Long> = _authGeneration.asStateFlow()

    val clientId: String get() = storage.spotifyClientId.replace(Regex("\\s+"), "")

    fun isConfigured(): Boolean = clientId.isNotBlank()

    fun isConnected(): Boolean = storage.spotifyRefreshToken.isNotBlank() || storage.spotifyAccessToken.isNotBlank()

    /** Persisted in SecureStorage so PKCE redirect survives OS process kill while browser is open. */
    var pendingVerifier: String = storage.spotifyPendingVerifier.ifBlank { Pkce.newVerifier() }
        private set

    var pendingState: String? = storage.spotifyPendingState.ifBlank { null }
        private set

    fun authUrl(
        state: String,
        redirectUri: String = REDIRECT_URI,
    ): String = buildAuthorizeUrl(authorizeUrl, state, redirectUri)

    /** Deep-link URL handled directly by the installed Spotify Android app (`com.spotify.music`). */
    fun inAppAuthUrl(
        state: String,
        redirectUri: String = REDIRECT_URI,
    ): String = buildAuthorizeUrl(inAppAuthorizeUrl, state, redirectUri)

    private fun buildAuthorizeUrl(
        baseUrl: String,
        state: String,
        redirectUri: String,
    ): String {
        val cid = clientId
        require(cid.isNotBlank()) { "Spotify Client ID is required before connecting" }
        pendingVerifier = Pkce.newVerifier()
        pendingState = state
        storage.spotifyPendingVerifier = pendingVerifier
        storage.spotifyPendingState = state
        val challenge = Pkce.challengeFrom(pendingVerifier)
        val encodedScope = enc(SCOPE).replace("+", "%20")
        return "$baseUrl?client_id=${enc(cid)}&response_type=code&redirect_uri=${enc(redirectUri)}" +
            "&scope=$encodedScope&state=${enc(state)}&code_challenge=$challenge&code_challenge_method=S256&show_dialog=true"
    }

    /** Verifies OAuth CSRF state when a pending flow exists. */
    fun verifyState(returnedState: String?): Boolean {
        val expected = pendingState ?: storage.spotifyPendingState.ifBlank { null } ?: return true
        return returnedState == expected
    }

    suspend fun exchangeCode(
        code: String,
        redirectUri: String = REDIRECT_URI,
    ): Boolean =
        mutex.withLock {
            if (offlineStrict()) return@withLock false
            val verifier = storage.spotifyPendingVerifier.ifBlank { pendingVerifier }
            val form =
                FormBody
                    .Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("redirect_uri", redirectUri)
                    .add("client_id", clientId)
                    .add("code_verifier", verifier)
                    .build()
            val ok = postToken(form)
            if (ok) {
                storage.spotifyPendingVerifier = ""
                storage.spotifyPendingState = ""
                pendingState = null
                _authGeneration.value += 1L
            }
            ok
        }

    suspend fun ensureValidToken(): String? =
        mutex.withLock {
            if (offlineStrict()) return@withLock null
            val access = storage.spotifyAccessToken
            val expiresAt = storage.spotifyTokenExpiresAtEpochSec
            val nowSec = clock.epochMillis() / 1000
            if (access.isNotBlank() && expiresAt - nowSec > REFRESH_MARGIN_SEC) return@withLock access
            if (storage.spotifyRefreshToken.isBlank()) return@withLock access.ifBlank { null }
            if (refreshLocked()) storage.spotifyAccessToken.ifBlank { null } else access.ifBlank { null }
        }

    suspend fun refresh(): Boolean = mutex.withLock { if (offlineStrict()) false else refreshLocked() }

    private suspend fun refreshLocked(): Boolean {
        if (offlineStrict()) return false
        val builder =
            FormBody
                .Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", storage.spotifyRefreshToken)
        if (clientId.isNotBlank()) builder.add("client_id", clientId)
        return postToken(builder.build(), clearOnInvalidGrant = true)
    }

    private suspend fun postToken(
        form: okhttp3.RequestBody,
        clearOnInvalidGrant: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val request =
                okhttp3.Request
                    .Builder()
                    .url(tokenUrl)
                    .post(form)
                    .build()
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val safeReason = extractErrorReason(body)
                    _lastError.value = "HTTP ${resp.code}: $safeReason"
                    if (clearOnInvalidGrant && resp.code == 400 && "invalid_grant" in body.lowercase()) {
                        disconnect()
                        _reauthRequired.value = true
                    }
                    return@withContext false
                }
                val root = json.parseToJsonElement(body).jsonObject
                storage.spotifyAccessToken = root["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val expiresIn = root["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600
                storage.spotifyTokenExpiresAtEpochSec = clock.epochMillis() / 1000 + expiresIn
                root["refresh_token"]?.jsonPrimitive?.contentOrNull?.let {
                    if (it.isNotBlank()) storage.spotifyRefreshToken = it
                }
                _connected.value = isConnected()
                _reauthRequired.value = false
                _lastError.value = null
                true
            }
        }

    fun disconnect() {
        storage.spotifyAccessToken = ""
        storage.spotifyRefreshToken = ""
        storage.spotifyTokenExpiresAtEpochSec = 0
        _connected.value = false
        _lastError.value = null
    }

    private fun extractErrorReason(body: String): String =
        runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val err = obj["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            listOf(err, desc).filter { it.isNotBlank() }.joinToString(" — ").ifBlank { "OAuth request rejected" }
        }.getOrDefault("OAuth request rejected")

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    companion object {
        const val REDIRECT_URI = "cavefm://spotify-callback"
        const val SCOPE =
            "user-read-playback-state user-modify-playback-state user-read-currently-playing " +
                "playlist-read-private playlist-read-collaborative user-library-read"
        const val REFRESH_MARGIN_SEC = 60L
    }
}
