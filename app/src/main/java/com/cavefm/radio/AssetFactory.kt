package com.cavefm.radio

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.MusicalBedSynth
import com.cavefm.audio.dsp.ProceduralSfxSynth
import com.cavefm.audio.dsp.TalkoverBedStyle
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.GeminiHttpError
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.SynthesisBudget
import com.cavefm.brain.SynthesisPurpose
import com.cavefm.brain.TtsGateway
import com.cavefm.core.TimeProvider
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.SegmentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Rendered asset inventory per folder. */
data class AssetCounts(
    val sfx: Int,
    val stingers: Int,
    val skits: Int,
    val fallbacks: Int,
) {
    val total: Int get() = sfx + stingers + skits + fallbacks
    val expected: Int get() = 3 + 15 + 10 + 10
}

/**
 * In-App Studio Asset Factory: renders the station bible into permanent
 * mastered .wav files under `filesDir/assets/{sfx,jingles,skits,fallback}/`.
 * Idempotent — existing files are skipped unless regenerated.
 */
class AssetFactory(
    private val assetsRoot: File,
    private val tts: TtsGateway,
    private val apiKey: () -> String,
    private val ttsModel: () -> String,
    private val clock: TimeProvider,
    private val routerProvider: (() -> GeminiRouter)? = null,
    private val rpmSpacerMs: Long = 1_500L,
    private val bedGain: () -> Float = { -18f },
    private val budget: SynthesisBudget? = null,
    private val voices: com.cavefm.brain.VoicePipeline? = null,
    private val lan: () -> com.cavefm.brain.LocalLanAiConfig = { com.cavefm.brain.LocalLanAiConfig() },
    private val offlineStrict: () -> Boolean = { false },
) {
    private val manifestStore = AssetManifestStore(File(assetsRoot, "manifest.json"))
    private val sfxDir get() = File(assetsRoot, "sfx")
    private val jinglesDir get() = File(assetsRoot, "jingles")
    private val skitsDir get() = File(assetsRoot, "skits")
    private val fallbackDir get() = File(assetsRoot, "fallback")

    fun counts(): AssetCounts =
        AssetCounts(
            sfx = sfxDir.listFiles { f -> f.extension == "wav" }?.size ?: 0,
            stingers = jinglesDir.listFiles { f -> f.extension == "wav" }?.size ?: 0,
            skits = skitsDir.listFiles { f -> f.extension == "wav" }?.size ?: 0,
            fallbacks = fallbackDir.listFiles { f -> f.extension == "wav" }?.size ?: 0,
        )

    /** Renders every missing asset (up to [maxClips] if reduced); reports progress, retries & cancellation. */
    suspend fun buildMissing(
        onProgress: (label: String, done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean = { false },
        maxClips: Int? = null,
    ): AssetCounts {
        ensureDirs()
        var done = 0
        val sfxJobs =
            listOf(
                "static_click.wav" to { ProceduralSfxSynth.generateStaticClick(SAMPLE_RATE) },
                "tuning_sweep.wav" to { ProceduralSfxSynth.generateTuningSweep(SAMPLE_RATE) },
                "sub_drop.wav" to { ProceduralSfxSynth.generateSubDrop(SAMPLE_RATE) },
            )
        sfxJobs.forEach { (name, gen) ->
            if (isCancelled()) return counts()
            val file = File(sfxDir, name)
            if (!file.exists()) writeWav(file, gen(), SAMPLE_RATE)
            done++
            onProgress("SFX $done/3", done, 3)
        }
        val allScripts = scripts()
        val scripts = if (maxClips != null) allScripts.take(maxClips.coerceAtLeast(1)) else allScripts
        if (offlineStrict()) {
            onProgress("Strict offline mode — local SFX ready, 0 network calls", 3, 3)
            return counts()
        }
        if (apiKey().isBlank() && !(voices != null && lan().enabled && lan().ttsEnabled)) {
            onProgress("SFX 3/3 ready — add Gemini key for voice assets", 3, 3)
            return counts()
        }
        val total = 3 + scripts.size
        var built = 0
        var reused = 0
        var failed = 0
        var retries = 0
        scripts.forEach { script ->
            if (isCancelled() || offlineStrict()) {
                onProgress("Cancelled: built $built, reused $reused, failed $failed, retries $retries", done, total)
                return counts()
            }
            if (inspectAsset(script).health != AssetHealth.VALID) {
                if (!reserveBatchSlot()) {
                    onProgress("Daily batch budget reached (built $built, reused $reused, night reserve protected)", done, total)
                    return counts()
                }
                val beforeUsed = budget?.snapshot()?.batchUsed ?: 0
                val res = runCatching { render(script) }.onFailure { if (it is CancellationException) throw it }
                val afterUsed = budget?.snapshot()?.batchUsed ?: beforeUsed
                if (afterUsed - beforeUsed > 1) retries += (afterUsed - beforeUsed - 1)
                if (res.isSuccess) built++ else failed++
                if (rpmSpacerMs > 0L) delay(rpmSpacerMs)
            } else {
                reused++
            }
            done++
            val extra =
                buildString {
                    if (failed > 0) append(", failed $failed")
                    if (retries > 0) append(", retries $retries")
                }
            onProgress("${script.title} $done/$total · built $built, reused $reused$extra", done, total)
        }
        return counts()
    }

    /** Avoid double-charging [SynthesisBudget] when [VoicePipeline] already acquires per attempt. */
    private fun reserveBatchSlot(): Boolean {
        val b = budget ?: return true
        return if (voices != null) b.canAcquire(SynthesisPurpose.BATCH) else b.tryAcquire(SynthesisPurpose.BATCH)
    }

    fun inspectAsset(script: PrebuiltScript): AssetInspection {
        val file = fileFor(script) ?: return AssetInspection(AssetManifestStore.keyOf(script), AssetHealth.MISSING)
        return manifestStore.inspect(script, file)
    }

    fun scripts() =
        DefaultStationBible.offlineFallbacks
            .mapIndexed { i, script ->
                script.copy(personaName = DefaultStationBible.defaultPersonas[i % 3].name)
            }.let {
                it.take(3) + DefaultStationBible.stingers.take(1) + DefaultStationBible.stingers.drop(1) +
                    it.drop(3) + DefaultStationBible.parodySkits
            }

    fun inspectAll(): List<AssetInspection> = scripts().map { inspectAsset(it) }

    suspend fun rebuildUnhealthy(
        scripts: List<PrebuiltScript>,
        isCancelled: () -> Boolean = { false },
    ): Int {
        ensureDirs()
        if (offlineStrict()) return 0
        var rebuilt = 0
        for (script in scripts) {
            if (isCancelled() || offlineStrict()) break
            if (inspectAsset(script).health != AssetHealth.VALID) {
                if (!reserveBatchSlot()) break
                val ok = runCatching { render(script) }.onFailure { if (it is CancellationException) throw it }.isSuccess
                if (ok) rebuilt++
                if (rpmSpacerMs > 0L) delay(rpmSpacerMs)
            }
        }
        return rebuilt
    }

    /** Re-renders one script (Regenerate All / individual tap). */
    suspend fun regenerate(script: PrebuiltScript): File? {
        if (offlineStrict() || !reserveBatchSlot()) return null
        return runCatching { render(script) }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    }

    private suspend fun render(script: PrebuiltScript): File {
        val file = fileFor(script) ?: error("unknown segment ${script.segmentType}")
        val persona = DefaultStationBible.defaultPersonas.firstOrNull { it.name == script.personaName }
        val voice = persona?.voiceName ?: DEFAULT_VOICE
        val directorNote = persona?.directorsNote.orEmpty()
        val caller = script.callerVoiceName
        val router = routerProvider?.invoke()
        val audio =
            if (voices != null) {
                voices
                    .render(
                        lan(),
                        com.cavefm.brain.TtsPrompt(directorNote, script.text, voiceName = voice, callerVoice = caller),
                        SynthesisPurpose.BATCH,
                    ).second
            } else if (router != null) {
                synthesizeViaRouter(router, directorNote, script.text, voice, caller)
            } else {
                tts.synthesize(apiKey(), ttsModel(), directorNote, script.text, voice, caller)
            }
        var mastered = BroadcastDspChain.trimSilenceAndFade(audio.samples, audio.sampleRate)
        mastered = BroadcastDspChain.process(mastered, audio.sampleRate, script.fxPreset)
        if (script.segmentType == SegmentType.PARODY_SKIT) {
            mastered = BroadcastDspChain.mixWithBed(mastered, ambientBed(audio.sampleRate), audio.sampleRate, bedGain())
        }
        if (script.segmentType == SegmentType.STINGER) {
            val click = ProceduralSfxSynth.generateStaticClick(audio.sampleRate)
            mastered = click + mastered
        }
        writeWav(file, mastered, audio.sampleRate)
        manifestStore.record(script, file, mastered.size.toFloat() / audio.sampleRate)
        return file
    }

    private suspend fun synthesizeViaRouter(
        router: GeminiRouter,
        directorNote: String,
        text: String,
        voice: String,
        caller: String?,
    ): com.cavefm.brain.TtsAudio {
        while (true) {
            val sel = router.selectTts()
            try {
                val audio = tts.synthesize(sel.key.apiKey, sel.model, directorNote, text, voice, caller)
                router.recordSuccess(sel.key.keyId, sel.model)
                return audio
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeminiHttpError) {
                router.recordError(sel.key.keyId, sel.model, e.code, e.body)
            } catch (e: Exception) {
                router.recordIoError(sel.key.keyId, sel.model)
            }
        }
    }

    private fun fileFor(script: PrebuiltScript): File? =
        when (script.segmentType) {
            SegmentType.STINGER -> File(jinglesDir, "stinger_${script.id}.wav")
            SegmentType.PARODY_SKIT -> File(skitsDir, "skit_${script.id}.wav")
            SegmentType.OFFLINE_FALLBACK -> File(fallbackDir, "fallback_${script.id}.wav")
            else -> null
        }

    /** Procedural musical talkover bed for skits (LOFI_PIANO / SUB_PULSE / VINYL_WARM). */
    private fun ambientBed(sampleRate: Int): FloatArray =
        MusicalBedSynth.generate(TalkoverBedStyle.LOFI_PIANO, sampleRate, durationSec = 8.0f, seed = 99L)

    private fun writeWav(
        file: File,
        samples: FloatArray,
        sampleRate: Int,
    ) {
        val shorts = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        file.parentFile?.mkdirs()
        val tmp = File.createTempFile("new-", ".part", file.parentFile)
        try {
            tmp.writeBytes(WavCodec.encode(shorts, sampleRate))
            check(WavCodec.decode(tmp.readBytes()).samples.isNotEmpty())
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    private fun ensureDirs() {
        listOf(sfxDir, jinglesDir, skitsDir, fallbackDir).forEach { it.mkdirs() }
    }

    companion object {
        const val SAMPLE_RATE = 24000
        const val DEFAULT_VOICE = "Charon"
    }
}
