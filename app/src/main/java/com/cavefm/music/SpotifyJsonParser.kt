package com.cavefm.music

import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.TrackInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Null-safe Spotify 2026 JSON parsers (handles JsonNull items and `items`/`tracks` fields). */
internal object SpotifyJsonParser {
    fun parseTrack(o: JsonObject): TrackInfo? {
        val item = (o["item"] as? JsonObject) ?: (o["track"] as? JsonObject) ?: o
        val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val artists =
            (item["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
        val artUrl =
            ((item["album"] as? JsonObject)?.get("images") as? JsonArray)
                ?.firstOrNull()
                ?.let { it as? JsonObject }
                ?.get("url")
                ?.jsonPrimitive
                ?.contentOrNull
        return TrackInfo(
            id = id,
            name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            artist = artists,
            albumArtUrl = artUrl,
            durationMs = item["duration_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            progressMs = o["progress_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            contextUri = (o["context"] as? JsonObject)?.get("uri")?.jsonPrimitive?.contentOrNull,
            shuffle = o["shuffle_state"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull(),
            repeatMode = o["repeat_state"]?.jsonPrimitive?.contentOrNull,
            isPlaying = o["is_playing"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false,
        )
    }

    fun parsePlaylists(items: JsonArray): List<SpotifyPlaylist> =
        items.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (id.isBlank()) return@mapNotNull null
            val images = o["images"] as? JsonArray
            val ownerObj = o["owner"] as? JsonObject
            val ownersArr = o["owners"] as? JsonArray
            val ownerName =
                ownerObj?.get("display_name")?.jsonPrimitive?.contentOrNull
                    ?: (ownersArr?.firstOrNull() as? JsonObject)?.get("display_name")?.jsonPrimitive?.contentOrNull
                    ?: ""
            val countContainer = (o["items"] as? JsonObject) ?: (o["tracks"] as? JsonObject)
            val trackCount =
                countContainer
                    ?.get("total")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.toIntOrNull() ?: 0
            SpotifyPlaylist(
                id = id,
                name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                owner = ownerName,
                trackCount = trackCount,
                uri = o["uri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                imageUrl =
                    (images?.firstOrNull() as? JsonObject)
                        ?.get("url")
                        ?.jsonPrimitive
                        ?.contentOrNull,
            )
        }
}
