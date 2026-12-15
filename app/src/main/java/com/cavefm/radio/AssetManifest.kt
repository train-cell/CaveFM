package com.cavefm.radio

import com.cavefm.audio.dsp.WavCodec
import com.cavefm.audio.playback.AudioPlayer
import com.cavefm.audio.playback.PlaybackResult
import com.cavefm.domain.model.PrebuiltScript
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

enum class AssetHealth { VALID, OUTDATED, MISSING, CORRUPT }

@Serializable
data class AssetManifestEntry(
    val id: String,
    val sha256: String,
    val durationSec: Float,
    val scriptHash: String,
    val fxPreset: String,
    val version: Int = MANIFEST_VERSION,
)

@Serializable
data class AssetManifest(
    val version: Int = MANIFEST_VERSION,
    val entries: Map<String, AssetManifestEntry> = emptyMap(),
)

data class AssetInspection(
    val id: String,
    val health: AssetHealth,
    val durationSec: Float = 0f,
    val sha256: String = "",
)

const val MANIFEST_VERSION = 1

/** SHA-256 clip health manifest: flags missing, outdated, and corrupt WAVs before live use. */
class AssetManifestStore(
    private val manifestFile: File,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): AssetManifest =
        runCatching {
            if (!manifestFile.exists()) return AssetManifest()
            json.decodeFromString(AssetManifest.serializer(), manifestFile.readText())
        }.getOrDefault(AssetManifest())

    fun save(manifest: AssetManifest) {
        manifestFile.parentFile?.mkdirs()
        val tmp = File(manifestFile.parentFile, "${manifestFile.name}.tmp")
        tmp.writeText(json.encodeToString(AssetManifest.serializer(), manifest))
        tmp.renameTo(manifestFile)
    }

    fun record(
        script: PrebuiltScript,
        file: File,
        durationSec: Float,
    ): AssetManifestEntry {
        val key = keyOf(script)
        val entry =
            AssetManifestEntry(
                id = key,
                sha256 = sha256Hex(file.readBytes()),
                durationSec = durationSec,
                scriptHash = scriptDigest(script),
                fxPreset = script.fxPreset.name,
            )
        val cur = load()
        save(cur.copy(entries = cur.entries + (key to entry)))
        return entry
    }

    fun inspect(
        script: PrebuiltScript,
        file: File,
    ): AssetInspection {
        val key = keyOf(script)
        if (!file.exists()) return AssetInspection(key, AssetHealth.MISSING)
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return AssetInspection(key, AssetHealth.CORRUPT)
        val decoded = runCatching { WavCodec.decode(bytes) }.getOrNull()
        if (decoded == null || decoded.samples.isEmpty() || decoded.sampleRate < 8000) {
            return AssetInspection(key, AssetHealth.CORRUPT)
        }
        val duration = decoded.samples.size.toFloat() / decoded.sampleRate
        val digest = sha256Hex(bytes)
        val entry = load().entries[key] ?: return AssetInspection(key, AssetHealth.OUTDATED, duration, digest)
        val matchesFile = entry.sha256 == digest
        val matchesScript = entry.scriptHash == scriptDigest(script) && entry.fxPreset == script.fxPreset.name
        val health =
            when {
                !matchesFile -> AssetHealth.CORRUPT
                !matchesScript -> AssetHealth.OUTDATED
                else -> AssetHealth.VALID
            }
        return AssetInspection(key, health, duration, digest)
    }

    companion object {
        fun keyOf(script: PrebuiltScript): String = "${script.segmentType.name}_${script.id}"

        fun scriptDigest(script: PrebuiltScript): String =
            sha256Hex("${script.personaName}|${script.text}|${script.callerVoiceName.orEmpty()}".toByteArray())

        fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

data class PreviewPlaybackResult(
    val success: Boolean,
    val playback: PlaybackResult? = null,
    val rejectedReason: String? = null,
)

/** Ensures auditions and clip previews never collide with an active live broadcast voice. */
class LivePlaybackPriorityGate(
    private val player: AudioPlayer,
) {
    private val liveActive = AtomicBoolean(false)
    val isLiveActive: Boolean get() = liveActive.get()

    fun setLiveActive(active: Boolean) {
        liveActive.set(active)
    }

    suspend fun playPreview(
        pcm: FloatArray,
        sampleRate: Int,
    ): PreviewPlaybackResult {
        if (liveActive.get()) return PreviewPlaybackResult(success = false, rejectedReason = "live_priority")
        val res = player.play(pcm, sampleRate, requiresPause = false)
        return PreviewPlaybackResult(success = res.success, playback = res, rejectedReason = res.errorMessage)
    }
}
