package com.cavefm.radio

import com.cavefm.brain.AvoidEntry
import com.cavefm.brain.BroadcastContext
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.UsedHeadlineDao
import com.cavefm.data.db.UsedHeadlineEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.SegmentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        val days = if (settings.language == LanguageMode.EN) ENGLISH_DAYS else GREEK_DAYS
        val day = days[now.dayOfWeek.value - 1]
        return now.format(DateTimeFormatter.ofPattern("HH:mm")) + " $day"
    }

    suspend fun weather(): String {
        weatherCache?.let { (at, v) -> if (clock.epochMillis() - at < CACHE_MS) return v }
        val s = settings
        val url =
            "$weatherUrl?latitude=${s.lat}&longitude=${s.lon}" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m"
        val fetched =
            withContext(Dispatchers.IO) {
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
                            "$temp°C ${wmoLabel(code, s.language)}"
                        }
                }.getOrNull()
            }
        if (fetched != null) {
            weatherCache = clock.epochMillis() to fetched
            return fetched
        }
        return weatherCache?.second
            ?: if (s.language == LanguageMode.EN) "${s.city} — weather unavailable" else "${s.city} — άγνωστος καιρός"
    }

    suspend fun headlines(): List<String> {
        newsCache?.let { (at, v) -> if (clock.epochMillis() - at < CACHE_MS) return v }
        val fetched = withContext(Dispatchers.IO) { settings.rssFeeds.flatMap { fetchFeed(it) } }
        val fresh = fetched.filterNot { usedHeadlines.exists(hashOf(it)) }
        val result = fresh.take(3)
        if (fetched.isNotEmpty()) newsCache = clock.epochMillis() to result
        return result
    }

    override suspend fun markHeadlineUsed(title: String) {
        usedHeadlines.insert(UsedHeadlineEntity(hashOf(title), title, clock.epochMillis()))
        newsCache = newsCache?.let { (at, list) -> at to list.filterNot { it == title } }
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
        private val ENGLISH_DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

        fun wmoLabel(
            code: Int,
            language: LanguageMode = LanguageMode.EL,
        ): String = if (language == LanguageMode.EN) wmoEnglish(code) else wmoGreek(code)

        private fun wmoGreek(code: Int): String =
            when (code) {
                0 -> "αίθριος"
                1, 2 -> "σχεδόν αίθριος"
                3 -> "συννεφιά"
                45, 48 -> "ομίχλη"
                51, 53, 55 -> "ψιχάλισμα"
                56, 57 -> "παγωμένο ψιχάλισμα"
                61, 63, 65 -> "βροχή"
                66, 67 -> "παγωμένη βροχή"
                71, 73, 75 -> "χιόνι"
                77 -> "χαλάζι"
                80, 81, 82 -> "βροχόπτωση"
                85, 86 -> "χιονόπτωση"
                95 -> "καταιγίδα"
                96, 99 -> "καταιγίδα με χάλαζα"
                else -> "μεταβλητός καιρός"
            }

        private fun wmoEnglish(code: Int): String =
            when (code) {
                0 -> "clear sky"
                1, 2 -> "partly cloudy"
                3 -> "overcast"
                45, 48 -> "fog"
                51, 53, 55 -> "drizzle"
                56, 57 -> "freezing drizzle"
                61, 63, 65 -> "rain"
                66, 67 -> "freezing rain"
                71, 73, 75 -> "snow"
                77 -> "hail"
                80, 81, 82 -> "rain showers"
                85, 86 -> "snow showers"
                95 -> "thunderstorm"
                96, 99 -> "thunderstorm with hail"
                else -> "changeable weather"
            }
    }
}
