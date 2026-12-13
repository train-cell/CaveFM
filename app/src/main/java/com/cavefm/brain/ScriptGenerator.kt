package com.cavefm.brain

import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings

/** Typed exception thrown when LLM returns unusable/empty scripts after retries. */
class ScriptGenerationException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

data class ScriptRequest(
    val persona: DjPersona,
    val settings: StationSettings,
    val context: BroadcastContext,
    val twoSpeaker: Boolean,
)

data class GeneratedScript(
    val text: String,
    val avoidSummary: String,
    val llmModel: String,
    val llmKeyId: String,
    val llmMs: Long,
    val repairs: Int,
    val effectiveTwoSpeaker: Boolean = false,
)

/**
 * Script orchestrator: router selection -> LLM -> sanitize -> word-count
 * guard -> (one repair retry for malformed CALLER_BIT) -> avoid summary.
 */
class ScriptGenerator(
    private val llm: LlmGateway,
    private val router: GeminiRouter,
    private val prompts: PromptBuilder,
    private val clock: TimeProvider,
) {
    private val tagPattern = Regex("\\[[^\\]]*\\]")
    private val allowedTags = setOf("[sighs]", "[chuckles]", "[laughs]", "[whispers]", "[short pause]")

    suspend fun generate(request: ScriptRequest): GeneratedScript {
        val system = prompts.systemInstruction(request.settings, request.persona, request.context.segment, request.twoSpeaker)
        val user = prompts.userContext(request.context, maxWordsFor(request))
        var repairs = 0
        var lastError: Throwable? = null

        repeat(2) { attempt ->
            val selection = router.selectLlm()
            val started = clock.epochMillis()
            try {
                val raw = llm.generate(selection.key.apiKey, selection.model, system, user)
                router.recordSuccess(selection.key.keyId, selection.model)
                var text = sanitize(raw)
                text = trimOverLength(text, maxWordsFor(request))
                if (text.isBlank()) {
                    repairs++
                    lastError = ScriptGenerationException("LLM returned empty script")
                    return@repeat
                }
                if (request.twoSpeaker && !hasCallerLines(text) && attempt == 0) {
                    repairs++
                    lastError = ScriptGenerationException("CALLER_BIT missing DJ:/CALLER: lines")
                    return@repeat
                }
                val llmMs = clock.epochMillis() - started
                return GeneratedScript(
                    text = text,
                    avoidSummary =
                        prompts.avoidSummary(
                            text,
                            request.context.timeLabel,
                            request.context.segment.name
                                .lowercase(),
                        ),
                    llmModel = selection.model,
                    llmKeyId = selection.key.keyId,
                    llmMs = llmMs,
                    repairs = repairs,
                    effectiveTwoSpeaker = request.twoSpeaker && hasCallerLines(text),
                )
            } catch (e: GeminiHttpError) {
                router.recordError(selection.key.keyId, selection.model, e.code, e.body)
                lastError = e
            } catch (e: Exception) {
                router.recordIoError(selection.key.keyId, selection.model)
                lastError = e
            }
        }
        throw lastError ?: ScriptGenerationException("Script generation failed")
    }

    private fun maxWordsFor(request: ScriptRequest): Int =
        if (request.twoSpeaker) request.settings.formatClock.maxMultiSpeakerWords else request.settings.formatClock.maxScriptWords

    /** Strip markdown fences (including optional language label), surrounding quotes and hallucinated tags. */
    fun sanitize(raw: String): String {
        var text = raw.trim()
        text = text.replace(Regex("^```[a-zA-Z0-9_-]*\\s*\\n?"), "").replace(Regex("\\n?```$"), "").trim()
        text = text.removeSurrounding("\"").removeSurrounding("'").trim()
        text =
            tagPattern.replace(text) { match ->
                if (match.value.lowercase() in allowedTags) match.value else ""
            }
        return text.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** Cleanly trim over-length output at the last sentence boundary. */
    fun trimOverLength(
        text: String,
        maxWords: Int,
    ): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= maxWords + 12) return text
        val kept = words.take(maxWords)
        val joined = kept.joinToString(" ")
        val boundary =
            Regex("(.*?[.!?;;])(\\s|$)")
                .findAll(joined)
                .lastOrNull()
                ?.groupValues
                ?.get(1)
        return (boundary ?: joined).trim()
    }

    private fun hasCallerLines(text: String): Boolean {
        val upper = text.uppercase()
        return "DJ:" in upper && "CALLER:" in upper
    }
}
