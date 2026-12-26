package com.cavefm.radio

import kotlinx.serialization.Serializable
import java.time.ZoneId
import java.time.ZonedDateTime

/** NEW-11: Named weekly show with days, local window (supports overnight wrap), DJ, mood, and optional source filter. */
@Serializable
data class WeeklyShow(
    val name: String,
    val days: List<Int>,
    val startMinute: Int,
    val endMinute: Int,
    val djName: String,
    val mood: String = "",
    val allowedSources: List<String> = emptyList(),
    val enabled: Boolean = true,
) {
    fun activeAt(now: ZonedDateTime): Boolean {
        if (!enabled || days.isEmpty()) return false
        val cur = now.hour * 60 + now.minute
        val dow = now.dayOfWeek.value
        val prevDow = if (dow == 1) 7 else dow - 1
        return if (startMinute < endMinute) {
            dow in days && cur in startMinute until endMinute
        } else if (startMinute > endMinute) {
            (dow in days && cur >= startMinute) || (prevDow in days && cur < endMinute)
        } else {
            false
        }
    }

    fun permitsSource(sourceType: MusicSourceType?): Boolean =
        allowedSources.isEmpty() || sourceType == null || sourceType.name in allowedSources
}

/** NEW-11: Picks the active show; manual DJ override and Quiet always win. */
object WeeklyShowScheduler {
    fun activeShow(
        shows: List<WeeklyShow>,
        now: ZonedDateTime,
        manualOverride: String?,
        voiceSuppressed: Boolean,
        sourceType: MusicSourceType? = null,
    ): WeeklyShow? {
        if (manualOverride != null || voiceSuppressed) return null
        return shows.firstOrNull { it.activeAt(now) && it.permitsSource(sourceType) }
    }

    /** DST-safe once-per-occurrence key using local date + start minute (handles autumn double-hour). */
    fun occurrenceKey(
        show: WeeklyShow,
        now: ZonedDateTime,
    ): String {
        val cur = now.hour * 60 + now.minute
        val anchorDate =
            if (show.startMinute > show.endMinute && cur < show.endMinute) {
                now.toLocalDate().minusDays(1)
            } else {
                now.toLocalDate()
            }
        return "${show.name}:$anchorDate:${show.startMinute}"
    }

    fun conflicts(shows: List<WeeklyShow>): List<Pair<String, String>> {
        val enabled = shows.filter { it.enabled }
        val out = mutableListOf<Pair<String, String>>()
        enabled.forEachIndexed { i, a ->
            enabled.drop(i + 1).forEach { b ->
                if (overlapsAnyMinute(a, b)) out += a.name to b.name
            }
        }
        return out
    }

    private fun overlapsAnyMinute(
        a: WeeklyShow,
        b: WeeklyShow,
    ): Boolean {
        val base = ZonedDateTime.of(2026, 12, 21, 0, 0, 0, 0, ZoneId.of("UTC"))
        for (day in 0 until 7) {
            for (min in 0 until 1440) {
                val t = base.plusDays(day.toLong()).plusMinutes(min.toLong())
                if (a.activeAt(t) && b.activeAt(t)) return true
            }
        }
        return false
    }
}

/** NEW-12: Recurring radio column template & per-station user config. */
@Serializable
data class ColumnConfig(
    val id: String,
    val enabled: Boolean = false,
    val everyNTracks: Int = 8,
    val showName: String? = null,
)

data class ColumnTemplate(
    val id: String,
    val title: String,
    val fiction: Boolean,
    val everyNTracks: Int,
    val maxWords: Int,
)

data class ColumnState(
    val lastTopic: String? = null,
    val tracksSince: Int = 0,
    val aired: Int = 0,
)

object ColumnScheduler {
    val TEMPLATES =
        listOf(
            ColumnTemplate("city_stories", "Μικρές ιστορίες της πόλης", fiction = true, everyNTracks = 9, maxWords = 80),
            ColumnTemplate("shift_question", "Η ερώτηση της βάρδιας", fiction = false, everyNTracks = 7, maxWords = 45),
            ColumnTemplate("five_words", "Ιστορίες σε πέντε λέξεις", fiction = true, everyNTracks = 11, maxWords = 20),
        )

    private val TOPICS =
        mapOf(
            "city_stories" to listOf("τελευταίο λεωφορείο", "περίπτερο 3 π.μ.", "βροχή στην άσφαλτο", "ανοιχτό παράθυρο"),
            "shift_question" to listOf("πρώτος δίσκος", "καλύτερη διαδρομή νύχτας", "ήχος της πόλης", "αγαπημένο intro"),
            "five_words" to listOf("νύχτα", "ραδιόφωνο", "βροχή", "δρόμος"),
        )

    fun topicsFor(id: String): List<String> = TOPICS[id].orEmpty()

    fun activeTemplates(
        configs: List<ColumnConfig>,
        activeShowName: String?,
    ): List<ColumnTemplate> =
        configs.filter { it.enabled && (it.showName.isNullOrBlank() || it.showName == activeShowName) }.mapNotNull { cfg ->
            TEMPLATES.firstOrNull { it.id == cfg.id }?.copy(everyNTracks = cfg.everyNTracks.coerceIn(2, 50))
        }

    fun due(
        state: ColumnState,
        template: ColumnTemplate,
        quotaExhausted: Boolean,
    ): Boolean = !quotaExhausted && state.tracksSince >= template.everyNTracks

    fun topicFor(
        state: ColumnState,
        template: ColumnTemplate,
        alternatives: List<String>,
        seed: Long = 0L,
    ): String? {
        val pool = alternatives.filterNot { it == state.lastTopic }
        val list = pool.ifEmpty { alternatives }
        if (list.isEmpty()) return null
        val idx = kotlin.math.abs((seed + state.aired).toInt()) % list.size
        return list[idx]
    }

    fun onTrack(state: ColumnState) = state.copy(tracksSince = state.tracksSince + 1)

    fun onAired(
        state: ColumnState,
        topic: String?,
    ) = state.copy(tracksSince = 0, lastTopic = topic, aired = state.aired + 1)
}
