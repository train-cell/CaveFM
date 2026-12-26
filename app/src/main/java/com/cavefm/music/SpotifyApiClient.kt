package com.cavefm.music

import com.cavefm.core.RedactedLogger
import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Library seam consumed by [com.cavefm.ui.viewmodel.PlaylistsViewModel]: the four
 * Spotify calls the library screen needs, plus the last error label. Keeps the
 * ViewModel testable without a network client.
 */
interface SpotifyLibrary {
    val lastError: String?

    suspend fun playlists(): List<SpotifyPlaylist>

    suspend fun likedTracks(limit: Int = 50): List<TrackInfo>

    suspend fun queue(uri: String): Boolean

    suspend fun searchChecked(query: String): List<TrackInfo>
}

/**
 * 2026-compliant Spotify Web API client. Uses only active endpoints
 * (player, queue, playlists, saved tracks, play/pause, search, me) — never
 * deprecated catalog/feature endpoints. Handles 204, 401 refresh retry, 429
 * backoff, JsonNull items, and pagination.
 */
class SpotifyApiClient(
    private val http: OkHttpClient,
    private val auth: SpotifyAuthManager,
    private val baseUrl: String = "https://api.spotify.com/v1",
    private val clock: TimeProvider = SystemTimeProvider(),
    private val onRateLimit: () -> Unit = {},
    private val logger: RedactedLogger? = null,
    private val offlineStrict: () -> Boolean = { false },
) : SpotifyLibrary {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var rateLimitUntilEpochMs: Long = 0L

    @Volatile
    override var lastError: String? = null
        private set

    suspend fun currentUserDisplayName(): String? =
        get("/me")?.let { me ->
            val name = me["display_name"]?.jsonPrimitive?.contentOrNull ?: me["id"]?.jsonPrimitive?.contentOrNull
            val product = me["product"]?.jsonPrimitive?.contentOrNull
            val label = if (name != null && product != null) "$name • $product" else name
            logger?.i("Spotify profile: ${label ?: "unknown"}")
            label
        }

    suspend fun state(): TrackInfo? {
        val root = get("/me/player") ?: return null
        val playingType = root["currently_playing_type"]?.jsonPrimitive?.contentOrNull
        if (playingType != null && playingType != "track") return null
        return SpotifyJsonParser.parseTrack(root)
    }

    suspend fun nextInQueue(): TrackInfo? =
        get("/me/player/queue")?.let { root ->
            (root["queue"] as? JsonArray)
                ?.firstOrNull()
                ?.let { it as? JsonObject }
                ?.let { SpotifyJsonParser.parseTrack(it) }
        }

    /** Loads all user playlists across up to 4 pages (200 playlists). */
    override suspend fun playlists(): List<SpotifyPlaylist> {
        lastError = null
        val all = mutableListOf<SpotifyPlaylist>()
        var nextPath: String? = "/me/playlists?limit=50"
        var pages = 0
        while (nextPath != null && pages < 4) {
            val root = get(nextPath) ?: break
            val items = root["items"] as? JsonArray ?: break
            all += SpotifyJsonParser.parsePlaylists(items)
            val nextUrl = root["next"]?.jsonPrimitive?.contentOrNull
            nextPath = nextUrl?.removePrefix(baseUrl)?.takeIf { it.startsWith("/") }
            pages++
        }
        logger?.i("Spotify playlists loaded: ${all.size} (pages=$pages, err=${lastError ?: "none"})")
        return all
    }

    /** Loads up to 150 of the user's Liked Songs (`GET /v1/me/tracks`, requires `user-library-read`). */
    override suspend fun likedTracks(limit: Int): List<TrackInfo> {
        lastError = null
        val all = mutableListOf<TrackInfo>()
        var nextPath: String? = "/me/tracks?limit=${limit.coerceIn(1, 50)}"
        var pages = 0
        while (nextPath != null && pages < 3) {
            val root = get(nextPath) ?: break
            val items = root["items"] as? JsonArray ?: break
            all += items.mapNotNull { (it as? JsonObject)?.let { o -> SpotifyJsonParser.parseTrack(o) } }
            val nextUrl = root["next"]?.jsonPrimitive?.contentOrNull
            nextPath = nextUrl?.removePrefix(baseUrl)?.takeIf { it.startsWith("/") }
            pages++
        }
        logger?.i("Spotify liked tracks loaded: ${all.size} (pages=$pages, err=${lastError ?: "none"})")
        return all
    }

    suspend fun play(contextUri: String?): Boolean {
        val body =
            if (contextUri == null) {
                "{}"
            } else {
                buildJsonObject { put("context_uri", contextUri) }.toString()
            }
        return put("/me/player/play", body)
    }

    suspend fun playUris(uris: List<String>): Boolean {
        if (uris.isEmpty()) return false
        val body =
            buildJsonObject {
                putJsonArray("uris") { uris.take(50).forEach { add(it) } }
            }.toString()
        return put("/me/player/play", body)
    }

    suspend fun control(command: PlaybackCommand): Boolean =
        when (command) {
            PlaybackCommand.NEXT -> post("/me/player/next", null)
            PlaybackCommand.PREVIOUS -> post("/me/player/previous", null)
            PlaybackCommand.PLAY -> play(null)
            PlaybackCommand.PAUSE -> pause()
            PlaybackCommand.SHUFFLE_ON, PlaybackCommand.SHUFFLE_OFF ->
                put(
                    "/me/player/shuffle?state=${command == PlaybackCommand.SHUFFLE_ON}",
                    null,
                )
            PlaybackCommand.REPEAT_ONE -> put("/me/player/repeat?state=track", null)
            PlaybackCommand.REPEAT_ALL -> put("/me/player/repeat?state=context", null)
            PlaybackCommand.REPEAT_OFF -> put("/me/player/repeat?state=off", null)
        }

    suspend fun pause(): Boolean = put("/me/player/pause", null)

    override suspend fun queue(uri: String): Boolean = post("/me/player/queue?uri=${java.net.URLEncoder.encode(uri, "UTF-8")}", null)

    suspend fun search(query: String): List<TrackInfo> = searchResult(query).orEmpty()

    override suspend fun searchChecked(query: String): List<TrackInfo> = checkNotNull(searchResult(query))

    private suspend fun searchResult(query: String): List<TrackInfo>? {
        val root =
            get("/search?type=track&limit=5&q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                ?: return null
        val items = (root["tracks"] as? JsonObject)?.get("items") as? JsonArray ?: return null
        return items.mapNotNull { (it as? JsonObject)?.let { o -> SpotifyJsonParser.parseTrack(o) } }
    }

    private suspend fun get(path: String): JsonObject? {
        if (offlineStrict() || clock.epochMillis() < rateLimitUntilEpochMs) return null
        val token = auth.ensureValidToken() ?: return null
        val (status, result) = execute(buildGet(path).build(), token, path)
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return null
            return execute(buildGet(path).build(), fresh, path).second
        }
        return result
    }

    private suspend fun put(
        path: String,
        body: String?,
    ): Boolean {
        if (offlineStrict() || clock.epochMillis() < rateLimitUntilEpochMs) return false
        val token = auth.ensureValidToken() ?: return false
        val builder =
            Request
                .Builder()
                .url("$baseUrl$path")
                .put((body ?: "").toRequestBodyJson())
        val status = executeRaw(builder, token, "PUT $path")
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return false
            return executeRaw(builder, fresh, "PUT $path") in 200..299
        }
        return status in 200..299
    }

    private suspend fun post(
        path: String,
        body: String?,
    ): Boolean {
        if (offlineStrict() || clock.epochMillis() < rateLimitUntilEpochMs) return false
        val token = auth.ensureValidToken() ?: return false
        val builder =
            Request
                .Builder()
                .url("$baseUrl$path")
                .post((body ?: "").toRequestBodyJson())
        val status = executeRaw(builder, token, "POST $path")
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return false
            return executeRaw(builder, fresh, "POST $path") in 200..299
        }
        return status in 200..299
    }

    private fun buildGet(path: String) = Request.Builder().url("$baseUrl$path").get()

    private suspend fun execute(
        request: Request,
        token: String,
        pathLabel: String,
    ): Pair<Int, JsonObject?> =
        withContext(Dispatchers.IO) {
            val authed = request.newBuilder().header("Authorization", "Bearer $token").build()
            http.newCall(authed).execute().use { resp ->
                when {
                    resp.code == 204 -> resp.code to null
                    resp.code == 429 -> {
                        val retrySec = resp.header("Retry-After")?.toLongOrNull() ?: 10L
                        rateLimitUntilEpochMs = clock.epochMillis() + (retrySec + 1L) * 1000L
                        lastError = "Spotify rate limit (429), retry in ${retrySec}s"
                        logger?.w("Spotify GET $pathLabel -> 429 (retry ${retrySec}s)")
                        onRateLimit()
                        resp.code to null
                    }
                    resp.isSuccessful -> {
                        val body = resp.body?.string().orEmpty()
                        val parsed =
                            runCatching {
                                if (body.isBlank()) null else json.parseToJsonElement(body) as? JsonObject
                            }.onFailure { err ->
                                lastError = "Spotify parse error: ${err.message}"
                                logger?.w("Spotify GET $pathLabel parse failed", err)
                            }.getOrNull()
                        resp.code to parsed
                    }
                    else -> {
                        val errBody =
                            resp.body
                                ?.string()
                                .orEmpty()
                                .take(160)
                        lastError = "Spotify HTTP ${resp.code}: $errBody"
                        logger?.w("Spotify GET $pathLabel -> HTTP ${resp.code}: $errBody")
                        resp.code to null
                    }
                }
            }
        }

    private suspend fun executeRaw(
        builder: Request.Builder,
        token: String,
        label: String,
    ): Int =
        withContext(Dispatchers.IO) {
            http.newCall(builder.header("Authorization", "Bearer $token").build()).execute().use { resp ->
                if (resp.code == 429) {
                    val retrySec = resp.header("Retry-After")?.toLongOrNull() ?: 10L
                    rateLimitUntilEpochMs = clock.epochMillis() + (retrySec + 1L) * 1000L
                    onRateLimit()
                }
                if (!resp.isSuccessful && resp.code != 204) {
                    val errBody =
                        resp.body
                            ?.string()
                            .orEmpty()
                            .take(120)
                    lastError = "Spotify $label HTTP ${resp.code}: $errBody"
                    logger?.w("Spotify $label -> HTTP ${resp.code}: $errBody")
                }
                resp.code
            }
        }

    private fun String.toRequestBodyJson(): okhttp3.RequestBody = this.toRequestBody("application/json".toMediaType())
}
