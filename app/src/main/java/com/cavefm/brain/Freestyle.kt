package com.cavefm.brain

import com.cavefm.domain.model.SegmentType
import java.text.Normalizer

/** Directions only. The writer must invent the detail, wording and payoff on each take. */
internal class Freestyle {
    private val sketches =
        Deck(
            "Sell a useless luxury subscription. Let the fine print destroy the sales pitch.",
            "Give breathless sports commentary on a tiny domestic inconvenience. End with the replay verdict.",
            "Play the last message on a fictional helpline. The operator needs more help than the caller.",
            "Conduct an award ceremony for a completely ordinary object. Reveal who was robbed.",
            "Read a building manager's increasingly personal note about a shared hallway.",
            "Pitch a tiny escape room set inside a routine errand. Reveal the impossible exit condition.",
            "Give a museum tour of a present-day habit as a baffled future historian.",
            "Record a bootleg audio guide to a place nobody visits on purpose.",
            "Try to sell a ridiculous invention on late-night TV. Demonstrate its one fatal design flaw.",
            "Play a weary night-shift worker filing an incident report about a rebellious appliance.",
            "Review an everyday noise like a precious vinyl pressing. Give it a very specific score.",
            "Leave a voicemail for your future self. Catch yourself making the same mistake mid-message.",
            "Defend a minor everyday shortcut in a fictional courtroom. Accidentally convict yourself.",
            "Coach a mundane task like a championship fight. Throw in the towel at the smallest obstacle.",
            "Deliver a mock nature documentary about an urban ritual. Let the observer become the subject.",
            "Run a one-question quiz where the prize makes the winner immediately regret it.",
        )
    private val props =
        Deck(
            "an upside-down receipt",
            "a rattling key ring",
            "a forgotten jacket",
            "a half-charged phone",
            "a squeaky chair",
            "a suspiciously warm cassette",
            "a cold coffee with two straws",
            "one mismatched sock",
            "a faded bus ticket",
            "a handwritten price tag",
            "a buzzing doorbell",
            "a cracked mirror",
            "a bag of ice",
            "a broken umbrella",
            "a lonely headphone",
            "a roll of tape",
            "a blinking red light",
        )
    private val idents =
        Deck(
            "Hide the station name in a quick reversal.",
            "Build a two-beat call and response in your own voice.",
            "Slip the frequency into a tiny confession.",
            "Give an inanimate object a reason to tune in.",
            "Try a playful sound rhyme with a studio detail.",
            "Whisper an absurd secret and sign it with the station name.",
            "Cut a mock sponsor off with your own station ID.",
            "Make the listener picture one strange thing behind the mic.",
            "Make a sharp contrast between the street above and the music below.",
            "Invent a tiny ritual for the first beat of the next record.",
        )
    private val bridges =
        Deck(
            "Start mid-thought. Pivot to the next record in one unexpected turn.",
            "Admit a tiny mistake in the booth. Recover with a deadpan segue.",
            "Imagine a scene suggested by the title. Make it clear it is your imagination.",
            "Set up a quick expectation, interrupt yourself and reverse it.",
            "Ask one oddly specific question. Let the next beat answer.",
            "Pitch a ridiculous alternative job for the DJ and abandon it by the end.",
            "Give the moment a tiny cinematic detail, then get out of the way.",
            "Open with a dry aside to one listener. Land on the music without a slogan.",
        )

    fun direction(request: ScriptRequest): String {
        if (!request.settings.freestyle || request.twoSpeaker) return ""
        val idea =
            when (request.context.segment) {
                SegmentType.PARODY_SKIT ->
                    "Invent a fictional solo micro-sketch. Setup, escalation, final punchline. " +
                        sketches.draw() + " Work in " + props.draw() + " if it fits."
                SegmentType.STINGER -> "One short original station drop, no intro. " + idents.draw()
                SegmentType.TRACK_BRIDGE -> bridges.draw()
                else -> return ""
            }
        return "\nImprovise in character. $idea Use a new concrete detail. Avoid recent openings and punchlines. " +
            "Never invent real news, artist facts, listener messages or song metadata. Never read instructions aloud."
    }

    private class Deck(
        vararg val options: String,
    ) {
        private val remaining = ArrayDeque<String>()
        private var last: String? = null

        @Synchronized fun draw(): String {
            if (remaining.isEmpty()) {
                remaining.addAll(options.toList().shuffled())
                if (remaining.first() == last)remaining.addLast(remaining.removeFirst())
            }
            return remaining.removeFirst().also { last = it }
        }
    }
}

internal fun ScriptRequest.wordLimit(): Int {
    val cfg = settings.formatClock
    return when {
        twoSpeaker -> cfg.maxMultiSpeakerWords
        context.segment == SegmentType.STINGER -> minOf(14, cfg.maxScriptWords)
        context.segment == SegmentType.PARODY_SKIT -> minOf(55, cfg.maxScriptWords)
        else -> cfg.maxScriptWords
    }
}

private fun opening(text: String) =
    Normalizer
        .normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("""\[[^]]*]|\p{M}"""), "")
        .replace('ς', 'σ')
        .split(Regex("""[^\p{L}\p{N}]+"""))
        .filter(String::isNotEmpty)
        .take(7)

internal fun ScriptRequest.repeated(text: String): Boolean {
    if (!settings.freestyle ||
        twoSpeaker ||
        context.segment !in setOf(SegmentType.STINGER, SegmentType.PARODY_SKIT, SegmentType.TRACK_BRIDGE)
    ) {
        return false
    }
    val current = opening(text)
    return current.isNotEmpty() && context.avoidHistory.any { opening(it.firstWords) == current }
}
