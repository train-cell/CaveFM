package com.cavefm.radio

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.BroadcastDspV2
import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.audio.dsp.ProceduralSfxSynth
import com.cavefm.audio.dsp.ShiftSignatureSynth
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.AiProviderRegistry
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.ScriptGenerator
import com.cavefm.brain.ScriptRequest
import com.cavefm.brain.TtsPronunciationDictionary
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
    private val prebuiltAssetsRoot: File? = null,
    private val logger: com.cavefm.core.RedactedLogger? = null,
    private val localRegistryProvider: (() -> AiProviderRegistry?)? = null,
    private val voices: com.cavefm.brain.VoicePipeline =
        com.cavefm.brain.VoicePipeline(tts, {
            router
        }, { localRegistryProvider?.invoke() }, clock),
    private val bedDuckDbFor: (() -> Float)? = null,
) : BreakFactory {
    fun refresh(
        scripts: ScriptGenerator,
        router: GeminiRouter,
    ) {
        this.scripts = scripts
        this.router = router
    }

    override suspend fun produce(request: BreakRequest): BreakArtifact {
        if (request.settings.offlineStrict || !request.settings.freestyle) {
            prebuiltFor(request.segment)?.let { return it }
            if (request.settings.offlineStrict) {
                throw com.cavefm.brain.ProviderException(
                    com.cavefm.brain.ProviderError
                        .Offline("Strict offline mode"),
                )
            }
        }
        return try {
            renderLive(request)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val clip = prebuiltFor(request.segment) ?: throw e
            telemetry?.recordFailure(failureReason(e))
            clip
        }
    }

    private suspend fun renderLive(request: BreakRequest): BreakArtifact {
        val guard: () -> Boolean = { !request.metadataAllowedAtStart || request.privacyRecheck() }
        if (!guard()) throw kotlinx.coroutines.CancellationException("privacy_revoked")
        val llmStart = clock.epochMillis()
        val lan = request.settings.localLanAi
        val script =
            scripts.generatePreferred(
                ScriptRequest(
                    request.persona,
                    request.settings,
                    request.context,
                    request.twoSpeaker,
                    request.metadataAllowedAtStart,
                    request.privacyRecheck,
                ),
                localRegistryProvider,
            )
        val llmMs = clock.epochMillis() - llmStart
        telemetry?.recordLlm(llmMs)
        telemetry?.recordStage(request.breakId, PipelineStage.VOICE, script.llmModel, llmMs)
        repeat(script.repairs) { telemetry?.recordScriptRepair() }

        val ttsStart = clock.epochMillis()
        val useTwoSpeaker = script.effectiveTwoSpeaker
        val callerVoice = if (useTwoSpeaker) request.secondVoice ?: CALLER_VOICES.random() else null
        val spokenText = TtsPronunciationDictionary(request.settings.ttsPronunciations).forTts(script.text)
        val turns =
            if (callerVoice == null) {
                emptyList()
            } else {
                com.cavefm.audio.dsp.CallerBitAssembler
                    .parseTurns(spokenText)
            }
        val split = turns.size in 2..6 && request.segment == SegmentType.CALLER_BIT && request.secondVoice == null
        val (ttsSel, audio) =
            if (split) {
                renderCaller(request, turns, requireNotNull(callerVoice), guard)
            } else {
                voices.render(
                    lan,
                    com.cavefm.brain.TtsPrompt(
                        request.persona.directorsNote,
                        spokenText,
                        voiceName = request.persona.voiceName,
                        callerVoice = callerVoice,
                    ),
                    com.cavefm.brain.SynthesisPurpose.LIVE,
                    privacyGuard = guard,
                )
            }
        val ttsMs = clock.epochMillis() - ttsStart
        telemetry?.recordTts(ttsMs)
        telemetry?.recordStage(request.breakId, PipelineStage.DSP, ttsSel.model, ttsMs)

        val dspStart = clock.epochMillis()
        val trimmed = BroadcastDspChain.trimSilenceAndFade(audio.samples, audio.sampleRate)
        val deEssed = BroadcastDspV2.deEss(trimmed, audio.sampleRate)
        var mastered = if (split)deEssed else BroadcastDspChain.process(deEssed, audio.sampleRate, request.persona.fxPreset)
        if (request.secondVoice != null && mastered.size > 45 * audio.sampleRate)error("dialogue too long")
        if (request.settings.audio.duckMode.name == "PAUSE_RESUME_WITH_BED") {
            val style =
                runCatching {
                    com.cavefm.audio.dsp.TalkoverBedStyle
                        .valueOf(request.settings.talkoverBedStyle)
                }.getOrDefault(com.cavefm.audio.dsp.TalkoverBedStyle.NONE)
            if (style != com.cavefm.audio.dsp.TalkoverBedStyle.NONE) {
                val bed =
                    com.cavefm.audio.dsp.MusicalBedSynth
                        .generate(style, audio.sampleRate)
                val duckDb = bedDuckDbFor?.invoke() ?: request.settings.audio.bedDuckDb
                mastered = BroadcastDspChain.mixWithBed(mastered, bed, audio.sampleRate, duckDb)
            }
        }
        val gainDb = request.settings.audio.voiceGainDb
        if (gainDb != 0f) {
            val gain = 10.0.pow(gainDb.toDouble() / 20.0).toFloat()
            mastered = DynamicsProcessor.limit(FloatArray(mastered.size) { mastered[it] * gain })
        }
        if (request.settings.audio.prependStaticSfx && request.segment != SegmentType.OFFLINE_FALLBACK) {
            val leadSfx =
                when (request.segment) {
                    SegmentType.SHIFT_HANDOVER ->
                        BroadcastDspV2.crossfadeStitch(
                            ProceduralSfxSynth.generateTuningSweep(audio.sampleRate),
                            audio.sampleRate,
                            ShiftSignatureSynth.forPersona(request.persona.name, audio.sampleRate),
                            audio.sampleRate,
                        )
                    SegmentType.NEWS_BULLETIN, SegmentType.PARODY_SKIT -> ProceduralSfxSynth.generateSubDrop(audio.sampleRate)
                    else -> ProceduralSfxSynth.generateStaticClick(audio.sampleRate)
                }
            mastered = BroadcastDspV2.crossfadeStitch(leadSfx, audio.sampleRate, mastered, audio.sampleRate)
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

    private suspend fun renderCaller(
        request: BreakRequest,
        turns: List<com.cavefm.audio.dsp.SpeakerTurn>,
        caller: String,
        guard: () -> Boolean,
    ): Pair<com.cavefm.brain.RouterSelection, com.cavefm.brain.TtsAudio> {
        var selection: com.cavefm.brain.RouterSelection? = null
        var frames = 0
        val parts =
            turns.map { turn ->
                val voice = if (turn.speaker == "DJ")request.persona.voiceName else caller
                val (sel, audio) =
                    voices.render(
                        request.settings.localLanAi,
                        com.cavefm.brain.TtsPrompt(request.persona.directorsNote, turn.text, voiceName = voice),
                        com.cavefm.brain.SynthesisPurpose.LIVE,
                        privacyGuard = guard,
                    )
                selection = sel
                val pcm = BroadcastDspV2.resampleFloat(audio.samples, audio.sampleRate, 24000)
                frames += pcm.size
                require(frames <= 43 * 24000)
                com.cavefm.audio.dsp
                    .SpeakerAudio(turn.speaker, pcm)
            }
        val joined =
            com.cavefm.audio.dsp.CallerBitAssembler
                .assembleTurns(parts, 24000, request.persona.fxPreset)
        return requireNotNull(selection) to com.cavefm.brain.TtsAudio(joined, 24000)
    }

    private val rotation = ClipRotation()

    private fun prebuiltFor(segment: SegmentType): BreakArtifact? {
        val root = prebuiltAssetsRoot ?: return null
        val folder =
            when (segment) {
                SegmentType.STINGER -> File(root, "jingles")
                SegmentType.PARODY_SKIT -> File(root, "skits")
                else -> return null
            }
        val (file, duration) = rotation.next(folder) ?: return null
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
    private val rotation = ClipRotation()

    override suspend fun random(): BreakArtifact? {
        val (file, duration) = rotation.next(fallbackDir) ?: return null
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

private class ClipRotation {
    private val last = mutableMapOf<File, File>()

    @Synchronized fun next(folder: File): Pair<File, Float>? {
        val clips =
            folder
                .listFiles()
                ?.filter { it.extension == "wav" }
                .orEmpty()
                .shuffled()
        return clips.sortedBy { it == last[folder] }.firstNotNullOfOrNull { file ->
            val seconds = runCatching { WavCodec.decode(file.readBytes()).durationSec }.getOrNull()
            if (seconds != null && seconds > 0f) {
                last[folder] = file
                file to seconds
            } else {
                null
            }
        }
    }
}
