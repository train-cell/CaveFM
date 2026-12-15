package com.cavefm.remote

import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.BroadcastDspV2
import com.cavefm.audio.dsp.DynamicsProcessor
import com.cavefm.audio.dsp.ProceduralSfxSynth
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.domain.model.FxPreset
import java.io.File
import java.util.UUID

data class CallInAiReply(
    val transcript: String,
    val djSamples: FloatArray,
    val sampleRate: Int,
)

data class CallInResult(
    val ok: Boolean,
    val transcript: String = "",
    val combinedSamples: FloatArray = FloatArray(0),
    val sampleRate: Int = 24_000,
    val error: String? = null,
)

/**
 * Listener Voice-Note Call-In Pipeline (`FEA-03`):
 * validates decoded WAV bounds (5–10s), requires explicit upload consent
 * (distinct from OS mic permission), processes caller voice with TELEPHONE_CALLER
 * DSP + hangup click, obtains AI DJ reply, and unconditionally deletes temp audio.
 */
class VoiceCallInProcessor(
    private val tempDir: File,
    private val aiResponder: suspend (ByteArray) -> CallInAiReply,
    private val minSec: Float = 5.0f,
    private val maxSec: Float = 10.0f,
) {
    suspend fun process(
        rawWavBytes: ByteArray,
        uploadConsent: Boolean,
        djPreset: FxPreset = FxPreset.FM_BROADCAST,
    ): CallInResult {
        if (!uploadConsent) return CallInResult(ok = false, error = "upload_consent_required")
        val decoded =
            runCatching { WavCodec.decode(rawWavBytes) }
                .getOrElse { return CallInResult(ok = false, error = "invalid_audio") }
        val duration = decoded.durationSec
        if (duration < minSec || duration > maxSec) {
            return CallInResult(ok = false, error = "duration_out_of_range")
        }
        tempDir.mkdirs()
        val tempFile = File(tempDir, "callin_${UUID.randomUUID()}.wav")
        return try {
            tempFile.writeBytes(rawWavBytes)
            val callerPcm = FloatArray(decoded.samples.size) { decoded.samples[it] / 32768f }
            val callerFx = BroadcastDspChain.process(callerPcm, decoded.sampleRate, FxPreset.TELEPHONE_CALLER)
            val reply = aiResponder(tempFile.readBytes())
            val djFx = BroadcastDspChain.process(reply.djSamples, reply.sampleRate, djPreset)
            val hangup =
                ProceduralSfxSynth
                    .generateStaticClick(decoded.sampleRate, seed = 55)
                    .copyOf((decoded.sampleRate * 0.08).toInt().coerceAtLeast(1))
            val withClick = BroadcastDspV2.crossfadeStitch(callerFx, decoded.sampleRate, hangup, decoded.sampleRate)
            val combined = BroadcastDspV2.crossfadeStitch(withClick, decoded.sampleRate, djFx, reply.sampleRate)
            CallInResult(
                ok = true,
                transcript = reply.transcript,
                combinedSamples = DynamicsProcessor.limit(combined, inPlace = true),
                sampleRate = decoded.sampleRate,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            CallInResult(ok = false, error = e.message ?: "callin_failed")
        } finally {
            tempFile.delete()
        }
    }
}
