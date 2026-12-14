package com.cavefm.brain

import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.StationSettings

/** One compact anti-repetition ring-buffer line. */
data class AvoidEntry(
    val timeLabel: String,
    val firstWords: String,
    val topic: String,
)

/** Everything the LLM needs for one segment, compressed to key-value lines. */
data class BroadcastContext(
    val segment: SegmentType,
    val shiftId: String,
    val djName: String,
    val timeLabel: String,
    val weather: String,
    val prevTrack: String?,
    val nextTrack: String?,
    val news: String?,
    val shoutout: String?,
    val avoidHistory: List<AvoidEntry> = emptyList(),
)

/**
 * Builds the deterministic, prefix-cacheable system instruction and the
 * token-compressed user context block. Static preamble ordering is fixed so
 * Gemini prefix-cache hits are maximised.
 */
class PromptBuilder {
    private val allowedTags = listOf("[sighs]", "[chuckles]", "[laughs]", "[whispers]", "[short pause]")
    private val bannedPhrases =
        listOf(
            "Καλώς ήρθατε πίσω",
            "Μείνετε συντονισμένοι",
            "Αυτό ήταν ένα καταπληκτικό κομμάτι",
        )

    fun systemInstruction(
        settings: StationSettings,
        persona: DjPersona,
        segment: SegmentType,
        twoSpeaker: Boolean,
    ): String {
        val language = persona.effectiveLanguage(settings.language)
        val langRule =
            when (language) {
                LanguageMode.EL -> "Respond in natural spoken Greek."
                LanguageMode.EN -> "Respond in natural spoken English."
                LanguageMode.BILINGUAL -> "Mix natural Greek and English the way an Athens pirate DJ actually talks."
            }
        val formatRule =
            if (twoSpeaker) {
                "Two speakers. Format every line strictly as `DJ: ...` or `CALLER: ...`."
            } else {
                "Single speaker. Output only the spoken words."
            }
        val toneRule =
            when {
                settings.edginess >= 8 ->
                    "Edginess ${settings.edginess}/10: razor-sharp, caustic GTA-style underground pirate satire. " +
                        "Deliver biting, unfiltered deadpan cynicism aimed at modern absurdities (algorithms, influencers, " +
                        "corporate buzzwords, traffic, overpriced coffee, toxic positivity, bad weather, sleepless nights). " +
                        "Go straight for a punchy hook and a savage closing sting — zero fake radio politeness. " +
                        "Strictly zero hate speech and zero slurs."
                settings.edginess >= 5 ->
                    "Edginess ${settings.edginess}/10: sharp cynical GTA-style satire, witty teasing of daily routines, " +
                        "zero hate speech, zero slurs."
                else ->
                    "Edginess ${settings.edginess}/10: dry understated underground wit, zero hate speech, zero slurs."
            }
        return buildString {
            append("You are ${persona.name}, ${persona.subtitle.ifBlank { "an underground FM DJ" }} on Cave FM 108.8.\n")
            append(persona.directorsNote.ifBlank { "Underground pirate radio host." })
            if (persona.styleRules.isNotBlank()) append(' ').append(persona.styleRules)
            append('\n').append(langRule).append('\n')
            append(toneRule).append('\n')
            append("Segment: ${segment.name}.\n")
            append(formatRule).append('\n')
            append("Approved expressive tags (1-3 max, only when earned): ${allowedTags.joinToString(", ")}.\n")
            append("Never use these robotic phrases: ${bannedPhrases.joinToString(", ")}.\n")
            append("Output ONLY raw spoken text. No markdown, no quotes, no stage directions outside approved tags.\n")
        }
    }

    fun userContext(
        context: BroadcastContext,
        maxWords: Int,
    ): String =
        buildString {
            append(
                "SEG: ${context.segment.name.lowercase()} | SHIFT: ${context.shiftId} | DJ: ${context.djName} | TIME: ${context.timeLabel}\n",
            )
            append("WX: ${context.weather}\n")
            append("PREV: ${context.prevTrack ?: "none"}\n")
            append("NEXT: ${context.nextTrack ?: "none"}\n")
            append("NEWS: ${context.news ?: "none"}\n")
            append("SHOUTOUT: ${context.shoutout ?: "none"}\n")
            append("LIMIT: $maxWords words.\n")
            if (context.avoidHistory.isNotEmpty()) {
                append("AVOID_RECENT:\n")
                context.avoidHistory.forEach { append("- ${it.timeLabel} | \"${it.firstWords}\" | topic:${it.topic}\n") }
            }
        }

    /** Compress raw transcripts into 1-line summaries (~65% token saving). */
    fun compressHistory(
        raw: List<String>,
        times: List<String>,
        topics: List<String>,
    ): List<AvoidEntry> =
        raw.mapIndexed { i, text ->
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val first7 = words.take(7).joinToString(" ")
            AvoidEntry(
                timeLabel = times.getOrElse(i) { "--:--" },
                firstWords = first7,
                topic = topics.getOrElse(i) { "general" },
            )
        }

    fun avoidSummary(
        transcript: String,
        timeLabel: String,
        topic: String,
    ): String {
        val words = transcript.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val first7 = words.take(7).joinToString(" ")
        return "$timeLabel | \"$first7\" | topic:$topic"
    }
}
