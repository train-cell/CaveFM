package com.cavefm.radio

import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.UsedHeadlineDao
import com.cavefm.data.db.UsedHeadlineEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.SegmentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Live context: station clock, cached Open-Meteo weather, deduped RSS headlines. */
class ContextEngine(
    private val http: OkHttpClient,
    private val settingsRepo: SettingsRepository,
    private val usedHeadlines: UsedHeadlineDao,
    private val clock: TimeProvider,
    private val weatherUrl: String = "https://api.open-meteo.com/v1/forecast",
) : ContextProvider {
    private val json = Json { ignoreUnknownKeys = true }
    private var weatherCache: Pair<Long, String>? = null
    private var newsCache: Pair<Long, List<String>>? = null

    private val settings get() = settingsRepo.settings.value

    fun localNow(): ZonedDateTime = clock.now(ZoneId.of(settings.timezone))

    fun timeLabel(): String {
        val now = localNow()
        val day = GREEK_DAYS[now.dayOfWeek.value - 1]
        return now.format(DateTimeFormatter.ofPattern("HH:mm")) + " $day"
    }

    suspend fun weather(): String {
        weatherCache?.let { (at, v) -> if (clock.epochMillis() - at < CACHE_MS) return v }
        val s = settings
        val url =
            "$weatherUrl?latitude=${s.lat}&longitude=${s.lon}" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m"
        val text =
            runCatching {
                http
                    .newCall(
                        okhttp3.Request
                            .Builder()
                            .url(url)
                            .get()
                            .build(),
                    ).execute()
                    .use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                        val cur = root["current"]?.jsonObject
                        val temp = cur?.get("temperature_2m")?.jsonPrimitive?.contentOrNull ?: "?"
                        val code =
                            cur
                                ?.get("weather_code")
                                ?.jsonPrimitive
                                ?.contentOrNull
                                ?.toIntOrNull() ?: 0
                        "$temp°C ${wmoLabel(code)}"
                    }
            }.getOrNull() ?: "${s.city} — άγνωστος καιρός"
        weatherCache = clock.epochMillis() to text
        return text
    }

    suspend fun headlines(): List<String> {
        newsCache?.let { (at, v) -> if (clock.epochMillis() - at < CACHE_MS) return v }
        val fetched = settings.rssFeeds.flatMap { fetchFeed(it) }
        val fresh = fetched.filterNot { usedHeadlines.exists(hashOf(it)) }
        val result = fresh.take(3)
        newsCache = clock.epochMillis() to result
        return result
    }

    override suspend fun markHeadlineUsed(title: String) {
        usedHeadlines.insert(UsedHeadlineEntity(hashOf(title), title, clock.epochMillis()))
    }

    override suspend fun freshHeadline(): String? = headlines().firstOrNull()

    private fun fetchFeed(url: String): List<String> =
        runCatching {
            val bytes =
                http
                    .newCall(
                        okhttp3.Request
                            .Builder()
                            .url(url)
                            .get()
                            .build(),
                    ).execute()
                    .use { if (it.isSuccessful) it.body?.bytes() else null } ?: return emptyList()
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(bytes.inputStream(), null)
            val titles = mutableListOf<String>()
            var inItem = false
            var inTitle = false
            val sb = StringBuilder()
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG ->
                        when (parser.name) {
                            "item" -> inItem = true
                            "title" ->
                                if (inItem) {
                                    inTitle = true
                                    sb.setLength(0)
                                }
                        }
                    XmlPullParser.TEXT -> if (inTitle) sb.append(parser.text)
                    XmlPullParser.END_TAG ->
                        when (parser.name) {
                            "title" ->
                                if (inTitle) {
                                    titles.add(sb.toString().trim())
                                    inTitle = false
                                }
                            "item" -> inItem = false
                        }
                }
            }
            titles
        }.getOrDefault(emptyList())

    override suspend fun snapshot(
        segment: SegmentType,
        shiftId: String,
        djName: String,
        prevTrack: String?,
        nextTrack: String?,
        shoutout: String?,
        avoidHistory: List<AvoidEntry>,
    ): BroadcastContext =
        BroadcastContext(
            segment = segment,
            shiftId = shiftId,
            djName = djName,
            timeLabel = timeLabel(),
            weather = weather(),
            prevTrack = prevTrack,
            nextTrack = nextTrack,
            news = if (segment == SegmentType.NEWS_BULLETIN) headlines().firstOrNull() else null,
            shoutout = shoutout,
            avoidHistory = avoidHistory,
        )

    private fun hashOf(s: String) =
        s
            .trim()
            .hashCode()
            .toLong()
            .toString()

    companion object {
        const val CACHE_MS = 30 * 60 * 1000L
        private val GREEK_DAYS = listOf("Δευτέρα", "Τρίτη", "Τετάρτη", "Πέμπτη", "Παρασκευή", "Σάββατο", "Κυριακή")

        fun wmoLabel(code: Int): String =
            when (code) {
                0 -> "άστραπτος"
                1, 2 -> "αιθριός"
                3 -> "συννεφιά"
                45, 48 -> "ομίχλη"
                51, 53, 55 -> "ψιχάλισμα"
                56, 57 -> "παγωμένο ψιχάλισμα"
                61, 63, 65 -> "βροχή"
                66, 67 -> "παγωμένη βροχή"
                71, 73, 75 -> "χιόνι"
                77 -> "χαλάζι"
                80, 81, 82 -> "βροχοπτωση"
                85, 86 -> "χιονοπτωση"
                95 -> "καταιγίδα"
                96, 99 -> "καταιγίδα με χάλαζα"
                else -> "μεταβλητός καιρός"
            }
    }
}
