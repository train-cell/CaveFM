package com.cavefm.brain

import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import kotlinx.coroutines.CancellationException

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
    private val logger: com.cavefm.core.RedactedLogger? = null,
) {
    private val tagPattern = Regex("\\[[^\\]]*\\]")
    private val allowedTags = setOf("[sighs]", "[chuckles]", "[laughs]", "[whispers]", "[short pause]")

    suspend fun generatePreferred(
        request: ScriptRequest,
        localRegistryProvider: (() -> AiProviderRegistry?)?,
    ): GeneratedScript {
        val lan = request.settings.localLanAi
        val registry = if (lan.enabled) localRegistryProvider?.invoke() else null
        return if (lan.enabled) {
            val pb = PromptBuilder()
            val sys = pb.systemInstruction(request.settings, request.persona, request.context.segment, request.twoSpeaker)
            val usr = pb.userContext(request.context, request.settings.formatClock.maxScriptWords)
            val lanRes =
                runCatching { requireNotNull(registry).completeLlm(LlmPrompt(sys, usr, lan.llmModel)) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            if (lanRes != null) {
                val clean = sanitize(lanRes.text, request.twoSpeaker)
                com.cavefm.brain.GeneratedScript(
                    text = clean,
                    avoidSummary =
                        pb.avoidSummary(
                            clean,
                            request.context.timeLabel,
                            request.context.segment.name
                                .lowercase(),
                        ),
                    llmModel = lanRes.model,
                    llmKeyId = lanRes.providerId,
                    llmMs = lanRes.latencyMs,
                    repairs = 0,
                    effectiveTwoSpeaker = request.twoSpeaker && "CALLER:" in clean.uppercase(),
                )
            } else if (!lan.permitsCloud) {
                throw com.cavefm.brain.ProviderException(
                    com.cavefm.brain.ProviderError
                        .Offline("Local-only LAN LLM failed"),
                )
            } else {
                generate(ScriptRequest(request.persona, request.settings, request.context, request.twoSpeaker))
            }
        } else {
            generate(
                ScriptRequest(request.persona, request.settings, request.context, request.twoSpeaker),
            )
        }
    }

    suspend fun generate(request: ScriptRequest): GeneratedScript {
        check(request.settings.localLanAi.permitsCloud)
        val system = prompts.systemInstruction(request.settings, request.persona, request.context.segment, request.twoSpeaker)
        val user = prompts.userContext(request.context, maxWordsFor(request))
        var repairs = 0
        var providerAttempts = 0
        var lastError: Throwable? = null
        val triedPairs = mutableSetOf<Pair<String, String>>()
        val timedOutModels = mutableSetOf<String>()

        while (providerAttempts < MAX_PROVIDER_ATTEMPTS) {
            val selection = router.selectLlm(excludeModels = timedOutModels, excludePairs = triedPairs)
            providerAttempts++
            val started = clock.epochMillis()
            try {
                val raw = llm.generate(selection.key.apiKey, selection.model, system, user)
                val llmMs = clock.epochMillis() - started
                router.recordSuccess(selection.key.keyId, selection.model, llmMs)
                var text = sanitize(raw, request.twoSpeaker)
                text = trimOverLength(text, maxWordsFor(request))
                if (text.isBlank()) {
                    repairs++
                    lastError = ScriptGenerationException("LLM returned empty script")
                    logger?.w("LLM ${selection.key.keyId}/${selection.model} returned blank (${llmMs}ms); repair #$repairs")
                    if (repairs >= MAX_CONTENT_REPAIRS) break
                    continue
                }
                if (request.twoSpeaker && !hasCallerLines(text) && repairs == 0) {
                    repairs++
                    lastError = ScriptGenerationException("CALLER_BIT missing DJ:/CALLER: lines")
                    logger?.w("LLM ${selection.key.keyId}/${selection.model} missing CALLER lines; retrying once")
                    continue
                }
                logger?.i("LLM OK ${selection.key.keyId}/${selection.model} in ${llmMs}ms (${text.length} chars)")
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeminiHttpError) {
                val elapsed = clock.epochMillis() - started
                triedPairs += selection.key.keyId to selection.model
                router.recordError(selection.key.keyId, selection.model, e.code, e.body)
                logger?.w("LLM HTTP ${e.code} on ${selection.key.keyId}/${selection.model} (${elapsed}ms) -> rotating")
                lastError = e
            } catch (e: Exception) {
                val elapsed = clock.epochMillis() - started
                triedPairs += selection.key.keyId to selection.model
                timedOutModels += selection.model
                router.recordIoError(selection.key.keyId, selection.model)
                logger?.w("LLM error on ${selection.key.keyId}/${selection.model} (${elapsed}ms): ${e.message} -> rotating")
                lastError = e
            }
        }
        throw lastError ?: ScriptGenerationException("Script generation failed")
    }

    companion object {
        private const val MAX_PROVIDER_ATTEMPTS = 16
        private const val MAX_CONTENT_REPAIRS = 2
    }

    private fun maxWordsFor(request: ScriptRequest): Int =
        if (request.twoSpeaker) request.settings.formatClock.maxMultiSpeakerWords else request.settings.formatClock.maxScriptWords

    /** Strip markdown fences, LLM meta preambles, surrounding quotes and hallucinated tags. */
    fun sanitize(
        raw: String,
        twoSpeaker: Boolean = false,
    ): String {
        var text = raw.trim()
        text = text.replace(Regex("^```[a-zA-Z0-9_-]*\\s*\\n?"), "").replace(Regex("\\n?```$"), "").trim()
        text = text.replace(Regex("^(?:Here(?:'s| is)[^\\n:]{0,60}:\\s*\\n+)", RegexOption.IGNORE_CASE), "").trim()
        if (!twoSpeaker) {
            text = text.replace(Regex("^(?:Direction|Style|Prompt|Script|Output|Host|DJ)\\s*:\\s*", RegexOption.IGNORE_CASE), "").trim()
        }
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
