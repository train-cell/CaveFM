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
    val metadataAllowedAtStart: Boolean = true,
    val privacyRecheck: () -> Boolean = { metadataAllowedAtStart },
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

    private val freestyle = Freestyle()

    private fun system(request: ScriptRequest) =
        prompts.systemInstruction(request.settings, request.persona, request.context.segment, request.twoSpeaker) +
            freestyle.direction(request)

    private fun clean(
        raw: String,
        request: ScriptRequest,
    ): String {
        val text = sanitize(raw, request.twoSpeaker)
        if (request.context.segment != com.cavefm.domain.model.SegmentType.STINGER)return trimOverLength(text, request.wordLimit())
        if (text.split(Regex("""\s+""")).size <= request.wordLimit())return text
        return ""
    }

    suspend fun generatePreferred(
        request: ScriptRequest,
        localRegistryProvider: (() -> AiProviderRegistry?)?,
    ): GeneratedScript {
        if (request.settings.offlineStrict) {
            throw ProviderException(ProviderError.Offline("Strict offline mode blocks all network LLM calls"))
        }
        val lan = request.settings.localLanAi
        if (!lan.enabled) return generate(request)
        val registry = localRegistryProvider?.invoke()
        try {
            repeat(MAX_CONTENT_REPAIRS) { attempt ->
                if (request.metadataAllowedAtStart && !request.privacyRecheck()) {
                    throw CancellationException("privacy_revoked")
                }
                val safeCtx =
                    com.cavefm.music.MetadataPrivacyGate
                        .sanitizeContext(request.context, request.privacyRecheck())
                val user = prompts.userContext(safeCtx, request.wordLimit())
                val res = requireNotNull(registry).completeLlm(LlmPrompt(system(request), user, lan.llmModel))
                val text = clean(res.text, request)
                if (text.isNotBlank() && !request.repeated(text)) {
                    return GeneratedScript(
                        text,
                        prompts.avoidSummary(
                            text,
                            request.context.timeLabel,
                            request.context.segment.name
                                .lowercase(),
                        ),
                        res.model,
                        res.providerId,
                        res.latencyMs,
                        attempt,
                        request.twoSpeaker && hasCallerLines(text),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Use the configured fallback policy below.
        }
        if (!lan.permitsCloud) throw ProviderException(ProviderError.Offline("Local-only LAN LLM failed"))
        return generate(request)
    }

    suspend fun generate(request: ScriptRequest): GeneratedScript {
        if (request.settings.offlineStrict) {
            throw ProviderException(ProviderError.Offline("Strict offline mode blocks cloud LLM calls"))
        }
        check(request.settings.localLanAi.permitsCloud)
        var system = system(request)
        var repairs = 0
        var providerAttempts = 0
        var lastError: Throwable? = null
        val triedPairs = mutableSetOf<Pair<String, String>>()
        val timedOutModels = mutableSetOf<String>()

        while (providerAttempts < MAX_PROVIDER_ATTEMPTS) {
            if (request.metadataAllowedAtStart && !request.privacyRecheck()) {
                throw CancellationException("privacy_revoked")
            }
            val safeCtx =
                com.cavefm.music.MetadataPrivacyGate
                    .sanitizeContext(request.context, request.privacyRecheck())
            val user = prompts.userContext(safeCtx, request.wordLimit())
            val selection = router.selectLlm(excludeModels = timedOutModels, excludePairs = triedPairs)
            providerAttempts++
            val started = clock.epochMillis()
            try {
                val raw = llm.generate(selection.key.apiKey, selection.model, system, user)
                val llmMs = clock.epochMillis() - started
                router.recordSuccess(selection.key.keyId, selection.model, llmMs)
                val text = clean(raw, request)
                if (text.isBlank() || request.repeated(text)) {
                    repairs++
                    lastError = ScriptGenerationException("Empty, overlong or repeated script")
                    if (repairs >= MAX_CONTENT_REPAIRS) break
                    system = this.system(request) + "\nTry a different, shorter opening and a fresh ending."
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
        val overflow = Regex("""\S+""").findAll(text).drop(maxWords).firstOrNull() ?: return text
        val joined = text.substring(0, overflow.range.first).trimEnd()
        val boundary =
            Regex("[.!?;;](?=\\s|$)")
                .findAll(joined)
                .lastOrNull()
                ?.range
                ?.last
        return if (boundary == null) joined else joined.take(boundary + 1).trim()
    }

    private fun hasCallerLines(text: String): Boolean {
        val upper = text.uppercase()
        return "DJ:" in upper && "CALLER:" in upper
    }
}
