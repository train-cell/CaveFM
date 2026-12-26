package com.cavefm.brain

import com.cavefm.core.TimeProvider
import kotlinx.coroutines.CancellationException

val LocalLanAiConfig.permitsCloud: Boolean
    get() = !enabled || (!localOnly && cloudFailoverEnabled)

/** The only production route to speech. Charge each cloud attempt including retries. */
class VoicePipeline(
    private val cloud: TtsGateway,
    private val currentRouter: () -> GeminiRouter,
    private val local: () -> AiProviderRegistry?,
    private val clock: TimeProvider,
    private val budget: SynthesisBudget? = null,
    private val offlineStrict: () -> Boolean = { false },
) {
    suspend fun render(
        lan: LocalLanAiConfig,
        prompt: TtsPrompt,
        purpose: SynthesisPurpose,
        privacyGuard: (() -> Boolean)? = null,
    ): Pair<RouterSelection, TtsAudio> {
        if (offlineStrict()) throw ProviderException(ProviderError.Offline("Strict offline mode blocks all TTS network calls"))
        if (privacyGuard != null && !privacyGuard()) throw CancellationException("privacy_revoked")
        if (lan.enabled && lan.ttsEnabled) {
            try {
                val audio = local()?.speakTts(prompt) ?: error("Missing LAN TTS")
                return RouterSelection(KeySlot("lan", ""), lan.ttsModel.ifBlank { "tts-1" }) to audio
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!lan.permitsCloud)throw e
            }
        }
        check(lan.permitsCloud) { "Local speech unavailable and cloud fallback disabled" }
        val router = currentRouter()
        val tried = mutableSetOf<Pair<String, String>>()
        while (true) {
            if (offlineStrict()) throw ProviderException(ProviderError.Offline("Strict offline mode active"))
            if (privacyGuard != null && !privacyGuard()) throw CancellationException("privacy_revoked")
            val sel = router.selectTts(excludePairs = tried)
            check(budget?.tryAcquire(purpose) != false) { "Daily synthesis budget reached" }
            val started = clock.epochMillis()
            tried += sel.key.keyId to sel.model
            try {
                val audio =
                    cloud.synthesize(
                        sel.key.apiKey,
                        sel.model,
                        prompt.directorNote,
                        prompt.script,
                        prompt.voiceName,
                        prompt.callerVoice,
                    )
                router.recordSuccess(sel.key.keyId, sel.model, clock.epochMillis() - started)
                return sel to audio
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (
                e: GeminiHttpError,
            ) {
                router.recordError(sel.key.keyId, sel.model, e.code, e.body)
            } catch (e: Exception) {
                router.recordIoError(sel.key.keyId, sel.model)
            }
        }
    }
}
