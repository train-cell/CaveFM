package com.cavefm.radio

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.audio.dsp.ProceduralSfxSynth
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.GeminiHttpError
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.ScriptGenerator
import com.cavefm.brain.ScriptRequest
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.CALLER_VOICES
import com.cavefm.domain.model.SegmentType
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlin.math.pow

/**
 * Production [BreakFactory]: ScriptGenerator -> Gemini TTS -> broadcast DSP ->
 * mastered .wav in the breaks cache. Records router success/error per stage.
 */
class LiveBreakFactory(
    private var scripts: ScriptGenerator,
    private var router: GeminiRouter,
    private val tts: GeminiTtsClient,
    private val breaksDir: File,
    private val clock: TimeProvider,
    private val telemetry: com.cavefm.radio.TelemetrySink? = null,
    private val prebuiltAssetsRoot: File? = null,
    private val logger: com.cavefm.core.RedactedLogger? = null,
) : BreakFactory {
    fun refresh(
        scripts: ScriptGenerator,
        router: GeminiRouter,
    ) {
        this.scripts = scripts
        this.router = router
    }

    override suspend fun produce(request: BreakRequest): BreakArtifact {
        prebuiltFor(request.segment)?.let { return it }

        val llmStart = clock.epochMillis()
        val script =
            scripts.generate(
                ScriptRequest(request.persona, request.settings, request.context, request.twoSpeaker),
            )
        val llmMs = clock.epochMillis() - llmStart
        telemetry?.recordLlm(llmMs)
        repeat(script.repairs) { telemetry?.recordScriptRepair() }

        val ttsStart = clock.epochMillis()
        val useTwoSpeaker = script.effectiveTwoSpeaker
        val callerVoice = if (useTwoSpeaker) CALLER_VOICES.random() else null
        val (ttsSel, audio) = synthesizeWithFailover(request, script.text, callerVoice)
        val ttsMs = clock.epochMillis() - ttsStart
        telemetry?.recordTts(ttsMs)

        val dspStart = clock.epochMillis()
        val trimmed = BroadcastDspChain.trimSilenceAndFade(audio.samples, audio.sampleRate)
        var mastered = BroadcastDspChain.process(trimmed, audio.sampleRate, request.persona.fxPreset)
        val gainDb = request.settings.audio.voiceGainDb
        if (gainDb != 0f) {
            val gain = 10.0.pow(gainDb.toDouble() / 20.0).toFloat()
            mastered = DynamicsProcessor.limit(FloatArray(mastered.size) { mastered[it] * gain })
        }
        if (request.settings.audio.prependStaticSfx && request.segment != SegmentType.OFFLINE_FALLBACK) {
            val click = ProceduralSfxSynth.generateStaticClick(audio.sampleRate)
            mastered = click + mastered
        }
        val dspMs = clock.epochMillis() - dspStart
        telemetry?.recordDsp(dspMs)
        logger?.i("Break mastered ${request.segment}: LLM=${llmMs}ms(${script.llmModel}) TTS=${ttsMs}ms(${ttsSel.model}) DSP=${dspMs}ms")

        breaksDir.mkdirs()
        val file = File(breaksDir, "break_${clock.epochMillis()}.wav")
        val shorts = ShortArray(mastered.size) { (mastered[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        file.writeBytes(WavCodec.encode(shorts, audio.sampleRate))
        return BreakArtifact(
            filePath = file.path,
            transcript = script.text,
            segmentType = request.context.segment,
            personaName = request.persona.name,
            durationSec = mastered.size.toFloat() / audio.sampleRate,
            llmModel = script.llmModel,
            llmKeyId = script.llmKeyId,
            ttsModel = ttsSel.model,
            ttsKeyId = ttsSel.key.keyId,
            llmMs = llmMs,
            ttsMs = ttsMs,
            dspMs = dspMs,
            avoidSummary = script.avoidSummary,
        )
    }

    private suspend fun synthesizeWithFailover(
        request: BreakRequest,
        scriptText: String,
        callerVoice: String?,
    ): Pair<com.cavefm.brain.RouterSelection, com.cavefm.brain.TtsAudio> {
        val triedPairs = mutableSetOf<Pair<String, String>>()
        while (true) {
            val sel = router.selectTts(excludePairs = triedPairs)
            try {
                val audio =
                    tts.synthesize(
                        apiKey = sel.key.apiKey,
                        model = sel.model,
                        directorNote = request.persona.directorsNote,
                        script = scriptText,
                        voiceName = request.persona.voiceName,
                        callerVoice = callerVoice,
                    )
                router.recordSuccess(sel.key.keyId, sel.model)
                return sel to audio
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeminiHttpError) {
                triedPairs += sel.key.keyId to sel.model
                router.recordError(sel.key.keyId, sel.model, e.code, e.body)
                logger?.w("TTS HTTP ${e.code} on ${sel.key.keyId}/${sel.model} -> rotating")
            } catch (e: Exception) {
                triedPairs += sel.key.keyId to sel.model
                router.recordIoError(sel.key.keyId, sel.model)
                logger?.w("TTS error on ${sel.key.keyId}/${sel.model}: ${e.message} -> rotating")
            }
        }
    }

    private fun prebuiltFor(segment: SegmentType): BreakArtifact? {
        val root = prebuiltAssetsRoot ?: return null
        val folder =
            when (segment) {
                SegmentType.STINGER -> File(root, "jingles")
                SegmentType.PARODY_SKIT -> File(root, "skits")
                else -> return null
            }
        val file = folder.listFiles()?.filter { it.extension == "wav" }?.randomOrNull() ?: return null
        val duration = runCatching { WavCodec.decode(file.readBytes()).durationSec }.getOrDefault(0f)
        return BreakArtifact(
            filePath = file.path,
            transcript = file.nameWithoutExtension.replace('_', ' '),
            segmentType = segment,
            personaName = "Cave FM",
            durationSec = duration,
            llmModel = "prebuilt",
            llmKeyId = "local",
            ttsModel = "prebuilt",
            ttsKeyId = "local",
            llmMs = 0,
            ttsMs = 0,
            dspMs = 0,
        )
    }
}

/** Random pre-rendered offline clip; keeps the station alive when Gemini dies. */
class AssetFallbackSource(
    private val fallbackDir: File,
) : FallbackSource {
    override suspend fun random(): BreakArtifact? {
        val files = fallbackDir.listFiles()?.filter { it.extension == "wav" }.orEmpty()
        val file = files.randomOrNull() ?: return null
        val duration =
            runCatching {
                WavCodec.decode(file.readBytes()).durationSec
            }.getOrDefault(0f)
        return BreakArtifact(
            filePath = file.path,
            transcript = "",
            segmentType = SegmentType.OFFLINE_FALLBACK,
            personaName = "Cave FM",
            durationSec = duration,
            llmModel = "offline",
            llmKeyId = "offline",
            ttsModel = "offline",
            ttsKeyId = "offline",
            llmMs = 0,
            ttsMs = 0,
            dspMs = 0,
        )
    }
}
