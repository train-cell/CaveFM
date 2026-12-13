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
) : BreakFactory {
    fun refresh(
        scripts: ScriptGenerator,
        router: GeminiRouter,
    ) {
        this.scripts = scripts
        this.router = router
    }

    override suspend fun produce(request: BreakRequest): BreakArtifact {
        val llmStart = clock.epochMillis()
        val script =
            scripts.generate(
                ScriptRequest(request.persona, request.settings, request.context, request.twoSpeaker),
            )
        val llmMs = clock.epochMillis() - llmStart
        telemetry?.recordLlm(llmMs)
        repeat(script.repairs) { telemetry?.recordScriptRepair() }

        val ttsSel = router.selectTts()
        val ttsStart = clock.epochMillis()
        val useTwoSpeaker = script.effectiveTwoSpeaker
        val callerVoice = if (useTwoSpeaker) CALLER_VOICES.random() else null
        val audio =
            try {
                tts.synthesize(
                    apiKey = ttsSel.key.apiKey,
                    model = ttsSel.model,
                    directorNote = request.persona.directorsNote,
                    script = script.text,
                    voiceName = request.persona.voiceName,
                    callerVoice = callerVoice,
                )
            } catch (e: GeminiHttpError) {
                router.recordError(ttsSel.key.keyId, ttsSel.model, e.code, e.body)
                throw e
            } catch (e: Exception) {
                router.recordIoError(ttsSel.key.keyId, ttsSel.model)
                throw e
            }
        router.recordSuccess(ttsSel.key.keyId, ttsSel.model)
        val ttsMs = clock.epochMillis() - ttsStart
        telemetry?.recordTts(ttsMs)

        val dspStart = clock.epochMillis()
        var mastered = BroadcastDspChain.process(audio.samples, audio.sampleRate, request.persona.fxPreset)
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
