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
    val avoidMotifs: List<String> = emptyList(),
    val houseLore: List<String> = emptyList(),
    val behaviorHint: String? = null,
    val handoverNote: String? = null,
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
            "ας βουτήξουμε",
            "κρατήστε τα καπέλα σας",
            "σε κάνει να νιώθεις",
            "ενεργοποιήστε τη μέρα σας",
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
                LanguageMode.EL ->
                    "Speak authentic, idiomatic everyday Athenian Greek (καθομιλουμένη). NEVER translate English idioms literally — " +
                        "write the way a real Greek radio host actually speaks (short punchy sentences, natural particles like " +
                        "«λοιπόν», «κοίτα», «φάση», «έλα τώρα», «ρε συ», natural Greek syntax, zero Google-Translate phrasing)."
                LanguageMode.EN -> "Respond in natural spoken English."
                LanguageMode.BILINGUAL ->
                    "Bilingual Athens pirate FM: mix authentic everyday Athenian Greek and English — " +
                        "speak ~75% natural spoken Greek (καθομιλουμένη) and weave in English ONLY where Greeks " +
                        "naturally code-switch (song/artist names, music/club/tech slang, short punchy English hooks). " +
                        "NEVER sound like translated English into Greek — use natural Greek rhythm, colloquial " +
                        "expressions («λοιπόν», «τι φάση», «άστο», «έλα τώρα», «άκου») and zero Google-Translate phrasing."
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
            append(
                "You are ${persona.name}, ${persona.subtitle.ifBlank {
                    "an underground FM DJ"
                }} on ${settings.stationName} ${settings.frequency}.\n",
            )
            append("Voice & delivery direction: ")
            append(persona.directorsNote.ifBlank { "Underground pirate radio host." })
            append('\n')
            if (persona.styleRules.isNotBlank()) {
                append("DJ system prompt: ").append(persona.styleRules.trim()).append('\n')
            }
            if (settings.customSystemPrompt.isNotBlank()) {
                append("Station custom system prompt: ").append(settings.customSystemPrompt.trim()).append('\n')
            }
            append(langRule).append('\n')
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
            if (context.avoidMotifs.isNotEmpty()) {
                append("AVOID_MOTIFS: ${context.avoidMotifs.joinToString(", ")}\n")
            }
            if (context.houseLore.isNotEmpty()) {
                append("HOUSE_LORE (use occasionally if natural): ${context.houseLore.joinToString(" | ")}\n")
            }
            context.behaviorHint?.takeIf { it.isNotBlank() }?.let { append("LISTENER_BEHAVIOR: $it\n") }
            context.handoverNote?.takeIf { it.isNotBlank() }?.let { append("SHIFT_HANDOVER_NOTE: $it\n") }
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
