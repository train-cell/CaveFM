package com.cavefm.radio

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.ProceduralSfxSynth
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.TtsGateway
import com.cavefm.core.TimeProvider
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.SegmentType
import java.io.File
import kotlin.random.Random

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
) {
    private val sfxDir get() = File(assetsRoot, "sfx")
    private val jinglesDir get() = File(assetsRoot, "jingles")
    private val skitsDir get() = File(assetsRoot, "skits")
    private val fallbackDir get() = File(assetsRoot, "fallback")

    fun counts(): AssetCounts =
        AssetCounts(
            sfx = sfxDir.listFiles()?.size ?: 0,
            stingers = jinglesDir.listFiles()?.size ?: 0,
            skits = skitsDir.listFiles()?.size ?: 0,
            fallbacks = fallbackDir.listFiles()?.size ?: 0,
        )

    /** Renders every missing asset; reports progress and honours cancellation. */
    suspend fun buildMissing(
        onProgress: (label: String, done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean = { false },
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
        val scripts =
            DefaultStationBible.stingers + DefaultStationBible.parodySkits +
                DefaultStationBible.offlineFallbacks
        val total = 3 + scripts.size
        scripts.forEach { script ->
            if (isCancelled()) return counts()
            val file = fileFor(script)
            if (file == null || !file.exists()) {
                runCatching { render(script) }
            }
            done++
            onProgress("${script.title} $done/$total", done, total)
        }
        return counts()
    }

    /** Re-renders one script (Regenerate All / individual tap). */
    suspend fun regenerate(script: PrebuiltScript): File? {
        val file = fileFor(script) ?: return null
        file.delete()
        return runCatching { render(script) }.getOrNull()
    }

    private suspend fun render(script: PrebuiltScript): File {
        val file = fileFor(script) ?: error("unknown segment ${script.segmentType}")
        val persona = DefaultStationBible.defaultPersonas.firstOrNull { it.name == script.personaName }
        val voice = persona?.voiceName ?: DEFAULT_VOICE
        val directorNote = persona?.directorsNote.orEmpty()
        val caller = script.callerVoiceName
        val audio = tts.synthesize(apiKey(), ttsModel(), directorNote, script.text, voice, caller)
        var mastered = BroadcastDspChain.process(audio.samples, audio.sampleRate, script.fxPreset)
        if (script.segmentType == SegmentType.PARODY_SKIT) {
            mastered = BroadcastDspChain.mixWithBed(mastered, ambientBed(audio.sampleRate), audio.sampleRate)
        }
        if (script.segmentType == SegmentType.STINGER) {
            val click = ProceduralSfxSynth.generateStaticClick(audio.sampleRate)
            mastered = click + mastered
        }
        writeWav(file, mastered, audio.sampleRate)
        return file
    }

    private fun fileFor(script: PrebuiltScript): File? =
        when (script.segmentType) {
            SegmentType.STINGER -> File(jinglesDir, "stinger_${script.id}.wav")
            SegmentType.PARODY_SKIT -> File(skitsDir, "skit_${script.id}.wav")
            SegmentType.OFFLINE_FALLBACK -> File(fallbackDir, "fallback_${script.id}.wav")
            else -> null
        }

    /** Low-level procedural bed for skits: filtered noise, -26 dBFS. */
    private fun ambientBed(sampleRate: Int): FloatArray {
        val n = sampleRate * 8
        val rnd = Random(99)
        val lp =
            com.cavefm.audio.dsp.BiquadFilter
                .lowPass(sampleRate, 900.0)
        return FloatArray(n) { lp.process(((rnd.nextFloat() * 2 - 1) * 0.05).toDouble()).toFloat() * 0.6f }
    }

    private fun writeWav(
        file: File,
        samples: FloatArray,
        sampleRate: Int,
    ) {
        val shorts = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        file.parentFile?.mkdirs()
        file.writeBytes(WavCodec.encode(shorts, sampleRate))
    }

    private fun ensureDirs() {
        listOf(sfxDir, jinglesDir, skitsDir, fallbackDir).forEach { it.mkdirs() }
    }

    companion object {
        const val SAMPLE_RATE = 24000
        const val DEFAULT_VOICE = "Charon"
    }
}
