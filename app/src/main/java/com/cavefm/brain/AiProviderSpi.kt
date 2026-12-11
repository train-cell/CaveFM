package com.cavefm.brain

import kotlinx.coroutines.CancellationException

/** Normalized provider failure taxonomy shared across cloud and local AI backends. */
sealed interface ProviderError {
    val detail: String

    data class RateLimited(
        override val detail: String,
    ) : ProviderError

    data class DailyQuota(
        override val detail: String,
    ) : ProviderError

    data class ModelNotFound(
        override val detail: String,
    ) : ProviderError

    data class AuthInvalid(
        override val detail: String,
    ) : ProviderError

    data class Offline(
        override val detail: String,
    ) : ProviderError

    data class Transient(
        override val detail: String,
    ) : ProviderError
}

class ProviderException(
    val error: ProviderError,
    cause: Throwable? = null,
) : RuntimeException(error.detail, cause)

data class LlmPrompt(
    val systemInstruction: String,
    val userPrompt: String,
    val preferredModel: String = "",
)

data class LlmResult(
    val text: String,
    val model: String,
    val providerId: String,
    val latencyMs: Long,
)

data class TtsPrompt(
    val directorNote: String,
    val script: String,
    val preferredModel: String = "",
    val voiceName: String = "Charon",
    val callerVoice: String? = null,
)

interface LlmProvider {
    val id: String
    val isCloud: Boolean

    suspend fun complete(prompt: LlmPrompt): LlmResult
}

interface TtsProvider {
    val id: String
    val isCloud: Boolean

    suspend fun speak(prompt: TtsPrompt): TtsAudio
}

/**
 * Unified provider registry supporting independent LLM and TTS pools, opt-in
 * cloud failover from local LAN providers, and strict CancellationException propagation.
 */
class AiProviderRegistry(
    private val llmProviders: List<LlmProvider>,
    private val ttsProviders: List<TtsProvider>,
    private val allowCloudFailover: Boolean = true,
) {
    suspend fun completeLlm(prompt: LlmPrompt): LlmResult {
        val eligible = llmProviders.filter { allowCloudFailover || !it.isCloud }
        if (eligible.isEmpty()) throw ProviderException(ProviderError.Offline("No eligible LLM providers"))
        var last: Throwable? = null
        for (provider in eligible) {
            try {
                return provider.complete(prompt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderException) {
                last = e
            } catch (e: Exception) {
                last = ProviderException(ProviderError.Transient(e.message ?: "LLM error"), e)
            }
        }
        throw last ?: ProviderException(ProviderError.Offline("All LLM providers failed"))
    }

    suspend fun speakTts(prompt: TtsPrompt): TtsAudio {
        val eligible = ttsProviders.filter { allowCloudFailover || !it.isCloud }
        if (eligible.isEmpty()) throw ProviderException(ProviderError.Offline("No eligible TTS providers"))
        var last: Throwable? = null
        for (provider in eligible) {
            try {
                return provider.speak(prompt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderException) {
                last = e
            } catch (e: Exception) {
                last = ProviderException(ProviderError.Transient(e.message ?: "TTS error"), e)
            }
        }
        throw last ?: ProviderException(ProviderError.Offline("All TTS providers failed"))
    }
}
