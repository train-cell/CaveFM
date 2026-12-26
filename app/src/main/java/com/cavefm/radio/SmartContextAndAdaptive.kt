package com.cavefm.radio

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/** Tracks artist streaks (3+) & early skips (<25%) without double-counting polls (`UPG-09`). */
class ListeningBehaviorTracker {
    private var lastTrack: TrackInfo? = null
    private var streakArtist: String = ""
    var artistStreak: Int = 0
        private set
    var lastTrackSkippedEarly: Boolean = false
        private set

    fun onPoll(
        track: TrackInfo?,
        allowsAiMetadata: Boolean,
    ) {
        if (track == null || !track.isPlaying) return
        val prev = lastTrack
        if (prev != null && prev.id == track.id) {
            if (track.progressMs > prev.progressMs) lastTrack = track
            return
        }
        lastTrackSkippedEarly = prev != null && prev.durationMs > 30_000L && prev.progressRatio < 0.25f
        if (allowsAiMetadata && track.artist.isNotBlank()) {
            if (track.artist.equals(streakArtist, ignoreCase = true)) {
                artistStreak++
            } else {
                streakArtist = track.artist
                artistStreak = 1
            }
        } else {
            streakArtist = ""
            artistStreak = 0
        }
        lastTrack = track
    }

    fun reset() {
        lastTrack = null
        streakArtist = ""
        artistStreak = 0
        lastTrackSkippedEarly = false
    }

    fun promptHint(allowsAiMetadata: Boolean): String? {
        if (!allowsAiMetadata) return null
        val parts = mutableListOf<String>()
        if (lastTrackSkippedEarly) parts += "Listener just skipped the previous track early."
        if (artistStreak >= 3 && streakArtist.isNotBlank()) {
            parts += "Listener is on a $artistStreak-track streak of $streakArtist."
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}

data class GeocodedCity(
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
)

/** Zero-key Open-Meteo geocoding lookup (`UPG-10`). Returns candidates for user confirmation before save. */
class OpenMeteoGeocoder(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://geocoding-api.open-meteo.com/v1/search",
    private val offlineStrict: () -> Boolean = { false },
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun search(query: String): List<GeocodedCity> =
        withContext(Dispatchers.IO) {
            if (offlineStrict()) return@withContext emptyList()
            val clean = query.trim()
            if (clean.length < 2) return@withContext emptyList()
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val req =
                Request
                    .Builder()
                    .url("$baseUrl?name=$encoded&count=5&language=en&format=json")
                    .get()
                    .build()
            runCatching {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val arr = root["results"]?.jsonArray ?: return@use emptyList()
                    arr.mapNotNull { el ->
                        val obj = el.jsonObject
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val lat = obj["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                        val lon = obj["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                        GeocodedCity(
                            name = name,
                            country = obj["country"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            latitude = lat,
                            longitude = lon,
                            timezone = obj["timezone"]?.jsonPrimitive?.contentOrNull ?: "UTC",
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
}

/** Adaptive pre-gen deadline calculator + shadow-mode missed/wasted evaluator (`UPG-12` / `A22`). */
class AdaptivePregenShadowEvaluator(
    private val minSamples: Int = 5,
) {
    var fixedMissed: Int = 0
        private set
    var adaptiveMissed: Int = 0
        private set
    var fixedWasted: Int = 0
        private set
    var adaptiveWasted: Int = 0
        private set

    fun recommendedLeadMs(
        p95Ms: Long?,
        sampleCount: Int,
    ): Long? {
        if (p95Ms == null || sampleCount < minSamples) return null
        return maxOf(25_000L, (p95Ms * 1.8).toLong())
    }

    fun observeTrack(
        durationMs: Long,
        actualPregenMs: Long,
        fixedRatio: Float,
        adaptiveLeadMs: Long,
        skippedBeforeEnd: Boolean,
    ) {
        if (durationMs <= 0L) return
        val fixedRemaining = (durationMs * (1f - fixedRatio)).toLong()
        val adaptiveRemaining = adaptiveLeadMs.coerceAtMost(durationMs)
        if (skippedBeforeEnd) {
            fixedWasted++
            adaptiveWasted++
            return
        }
        if (actualPregenMs > fixedRemaining) fixedMissed++
        if (actualPregenMs > adaptiveRemaining) adaptiveMissed++
    }
}

data class ShiftHandoverPlan(
    val twoSpeaker: Boolean,
    val outgoingName: String?,
    val outgoingVoice: String?,
    val incomingName: String,
    val incomingVoice: String,
    val approvedNote: String?,
)

/** Plans 2-DJ shift handover banter (`FEA-04`, `A13`) with safe 1-DJ fallback. */
object ShiftHandoverCoordinator {
    fun plan(
        outgoing: DjPersona?,
        incoming: DjPersona,
        approvedNote: String?,
    ): ShiftHandoverPlan {
        val canPair = outgoing != null && !outgoing.name.equals(incoming.name, ignoreCase = true)
        return ShiftHandoverPlan(
            twoSpeaker = canPair,
            outgoingName = if (canPair) outgoing?.name else null,
            outgoingVoice = if (canPair) outgoing?.voiceName else null,
            incomingName = incoming.name,
            incomingVoice = incoming.voiceName,
            approvedNote = approvedNote?.takeIf { it.isNotBlank() },
        )
    }
}

/** Optional hourly 45s 2-DJ debate gate (`FEA-13`) persisted across restarts. */
class HourlyDebateScheduler(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val intervalMs: Long = 60 * 60_000L,
) {
    fun isDue(
        enabled: Boolean,
        handoverPending: Boolean,
        rosterSize: Int,
    ): Boolean {
        if (!enabled || handoverPending || rosterSize < 2) return false
        val last = store.getString(KEY)?.toLongOrNull() ?: 0L
        return clock.epochMillis() - last >= intervalMs
    }

    fun markAired() {
        store.putString(KEY, clock.epochMillis().toString())
    }

    companion object {
        const val KEY = "hourly_debate_last_aired_ms"
    }
}

data class RssTopicPack(
    val id: String,
    val label: String,
    val feeds: List<String>,
)

/** Six curated topic RSS packs (`FEA-14`) with XXE-safe RSS + Atom parser. */
object CuratedRssPacks {
    val categories: List<RssTopicPack> =
        listOf(
            RssTopicPack("tech", "Tech / AI", listOf("https://hnrss.org/frontpage")),
            RssTopicPack("greece", "Greece News", listOf("https://www.in.gr/feed/", "https://www.tanea.gr/feed/")),
            RssTopicPack("music", "Music Industry", listOf("https://pitchfork.com/feed/feed-news/rss")),
            RssTopicPack("sports", "Sports", listOf("https://feeds.bbci.co.uk/sport/rss.xml")),
            RssTopicPack("culture", "Culture", listOf("https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml")),
            RssTopicPack("gaming", "Gaming", listOf("https://www.pcgamer.com/rss/")),
        )
}

/** XXE-safe RSS `<item>` and Atom `<entry>` title parser with HTML cleanup & dedup. */
object SafeFeedParser {
    private val htmlTags = Regex("<[^>]+>")

    fun parse(xmlBytes: ByteArray): List<String> {
        val textPreview = String(xmlBytes, Charsets.UTF_8)
        if ("<!DOCTYPE" in textPreview.uppercase() || "<!ENTITY" in textPreview.uppercase()) {
            return emptyList()
        }
        return runCatching {
            val dbf = DocumentBuilderFactory.newInstance()
            runCatching { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            dbf.isXIncludeAware = false
            dbf.isExpandEntityReferences = false
            val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
            val titles = linkedSetOf<String>()
            listOf("item", "entry").forEach { tag ->
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val children = nodes.item(i).childNodes
                    for (j in 0 until children.length) {
                        val child = children.item(j)
                        if (child.nodeName.equals("title", ignoreCase = true)) {
                            val clean = cleanHtml(child.textContent.orEmpty())
                            if (clean.isNotBlank()) titles += clean
                        }
                    }
                }
            }
            titles.toList()
        }.getOrDefault(emptyList())
    }

    private fun cleanHtml(raw: String): String =
        raw
            .replace(htmlTags, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
}
