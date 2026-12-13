package com.cavefm.music

import com.cavefm.core.SystemTimeProvider
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 2026-compliant Spotify Web API client. Uses only active endpoints
 * (player, queue, playlists, play/pause, search, me) — never deprecated
 * catalog/feature endpoints. Handles 204, 401 refresh retry, and 429 backoff.
 */
class SpotifyApiClient(
    private val http: OkHttpClient,
    private val auth: SpotifyAuthManager,
    private val baseUrl: String = "https://api.spotify.com/v1",
    private val clock: TimeProvider = SystemTimeProvider(),
    private val onRateLimit: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var rateLimitUntilEpochMs: Long = 0L

    suspend fun currentUserDisplayName(): String? = get("/me")?.get("display_name")?.jsonPrimitive?.contentOrNull

    suspend fun state(): TrackInfo? {
        val root = get("/me/player") ?: return null
        val playingType = root["currently_playing_type"]?.jsonPrimitive?.contentOrNull
        if (playingType != null && playingType != "track") return null
        return parseTrack(root)
    }

    suspend fun nextInQueue(): TrackInfo? =
        get("/me/player/queue")?.let { root ->
            root["queue"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject
                ?.let { parseTrack(it) }
        }

    suspend fun playlists(): List<SpotifyPlaylist> {
        val root = get("/me/playlists?limit=50") ?: return emptyList()
        val items = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val o = el.jsonObject
            val images = o["images"]?.jsonArray
            SpotifyPlaylist(
                id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                owner =
                    o["owner"]
                        ?.jsonObject
                        ?.get("display_name")
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?: o["owners"]
                            ?.jsonArray
                            ?.firstOrNull()
                            ?.jsonObject
                            ?.get("display_name")
                            ?.jsonPrimitive
                            ?.contentOrNull
                            .orEmpty(),
                trackCount =
                    o["tracks"]
                        ?.jsonObject
                        ?.get("total")
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.toIntOrNull() ?: 0,
                uri = o["uri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                imageUrl =
                    images
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("url")
                        ?.jsonPrimitive
                        ?.contentOrNull,
            )
        }
    }

    suspend fun play(contextUri: String?): Boolean {
        val body = if (contextUri == null) "{}" else """{"context_uri":"$contextUri"}"""
        return put("/me/player/play", body)
    }

    suspend fun pause(): Boolean = put("/me/player/pause", null)

    suspend fun queue(uri: String): Boolean = post("/me/player/queue?uri=${java.net.URLEncoder.encode(uri, "UTF-8")}", null)

    suspend fun search(query: String): List<TrackInfo> {
        val root =
            get("/search?type=track&limit=5&q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                ?: return emptyList()
        val items = root["tracks"]?.jsonObject?.get("items")?.jsonArray ?: return emptyList()
        return items.mapNotNull { parseTrack(it.jsonObject) }
    }

    private fun parseTrack(o: JsonObject): TrackInfo? {
        val item = o["item"]?.jsonObject ?: o
        val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return null
        return TrackInfo(
            id = id,
            name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            artist =
                item["artists"]
                    ?.jsonArray
                    ?.joinToString(", ") {
                        it.jsonObject["name"]
                            ?.jsonPrimitive
                            ?.contentOrNull
                            .orEmpty()
                    }.orEmpty(),
            albumArtUrl =
                item["album"]
                    ?.jsonObject
                    ?.get("images")
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("url")
                    ?.jsonPrimitive
                    ?.contentOrNull,
            durationMs = item["duration_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            progressMs = o["progress_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            isPlaying = o["is_playing"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false,
        )
    }

    private suspend fun get(path: String): JsonObject? {
        if (clock.epochMillis() < rateLimitUntilEpochMs) return null
        val token = auth.ensureValidToken() ?: return null
        val (status, result) = execute(buildGet(path).build(), token)
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return null
            return execute(buildGet(path).build(), fresh).second
        }
        return result
    }

    private suspend fun put(
        path: String,
        body: String?,
    ): Boolean {
        if (clock.epochMillis() < rateLimitUntilEpochMs) return false
        val token = auth.ensureValidToken() ?: return false
        val builder =
            Request
                .Builder()
                .url("$baseUrl$path")
                .put((body ?: "{}").toRequestBodyJson())
        val status = executeRaw(builder, token)
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return false
            return executeRaw(builder, fresh) in 200..299
        }
        return status in 200..299
    }

    private suspend fun post(
        path: String,
        body: String?,
    ): Boolean {
        if (clock.epochMillis() < rateLimitUntilEpochMs) return false
        val token = auth.ensureValidToken() ?: return false
        val builder =
            Request
                .Builder()
                .url("$baseUrl$path")
                .post((body ?: "").toRequestBodyJson())
        val status = executeRaw(builder, token)
        if (status == 401 && auth.refresh()) {
            val fresh = auth.ensureValidToken() ?: return false
            return executeRaw(builder, fresh) in 200..299
        }
        return status in 200..299
    }

    private fun buildGet(path: String) = Request.Builder().url("$baseUrl$path").get()

    private suspend fun execute(
        request: Request,
        token: String,
    ): Pair<Int, JsonObject?> =
        withContext(Dispatchers.IO) {
            val authed = request.newBuilder().header("Authorization", "Bearer $token").build()
            http.newCall(authed).execute().use { resp ->
                when {
                    resp.code == 204 -> resp.code to null
                    resp.code == 429 -> {
                        val retrySec = resp.header("Retry-After")?.toLongOrNull() ?: 10L
                        rateLimitUntilEpochMs = clock.epochMillis() + (retrySec + 1L) * 1000L
                        onRateLimit()
                        resp.code to null
                    }
                    resp.isSuccessful -> {
                        val body = resp.body?.string().orEmpty()
                        val parsed = if (body.isBlank()) null else json.parseToJsonElement(body).jsonObject
                        resp.code to parsed
                    }
                    else -> resp.code to null
                }
            }
        }

    private suspend fun executeRaw(
        builder: Request.Builder,
        token: String,
    ): Int =
        withContext(Dispatchers.IO) {
            http.newCall(builder.header("Authorization", "Bearer $token").build()).execute().use { resp ->
                if (resp.code == 429) {
                    val retrySec = resp.header("Retry-After")?.toLongOrNull() ?: 10L
                    rateLimitUntilEpochMs = clock.epochMillis() + (retrySec + 1L) * 1000L
                    onRateLimit()
                }
                resp.code
            }
        }

    private fun String.toRequestBodyJson(): okhttp3.RequestBody = this.toRequestBody("application/json".toMediaType())
}
