package com.cavefm.brain

import com.cavefm.audio.dsp.WavCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Typed failure when Gemini TTS returns missing or corrupt inline audio. */
class TtsDecodeException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Decoded TTS audio: normalised float PCM (-1..1) plus its sample rate. */
data class TtsAudio(
    val samples: FloatArray,
    val sampleRate: Int,
) {
    val durationSec: Float get() = if (sampleRate <= 0) 0f else samples.size.toFloat() / sampleRate
}

/** Seam so the Asset Factory and tests can replace the real TTS client. */
interface TtsGateway {
    suspend fun synthesize(
        apiKey: String,
        model: String,
        directorNote: String,
        script: String,
        voiceName: String,
        callerVoice: String? = null,
    ): TtsAudio
}

/**
 * OkHttp REST client for Gemini Native Audio TTS (1 & 2 speaker). Decodes
 * Base64 `inlineData` into float PCM, honouring `audio/L16;rate=NNNN` and
 * `audio/wav` mime types. The API key travels only in the `x-goog-api-key` header.
 */
class GeminiTtsClient(
    http: OkHttpClient,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) : TtsGateway {
    private val http: OkHttpClient =
        http
            .newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .callTimeout(22, TimeUnit.SECONDS)
            .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val ratePattern = Regex("rate=(\\d+)")

    override suspend fun synthesize(
        apiKey: String,
        model: String,
        directorNote: String,
        script: String,
        voiceName: String,
        callerVoice: String?,
    ): TtsAudio =
        withContext(Dispatchers.IO) {
            val isGemini38 = model.lowercase().startsWith("gemini-3.8")
            val cleanScript = if (isGemini38) toGemini38Tags(script.trim()) else script.trim()
            val primaryPayload = buildPayload(cleanScript, directorNote, voiceName, callerVoice, useSpeechMetadata = isGemini38)
            val resp1 = executePost(apiKey, model, primaryPayload)
            if (resp1.first == 400 && isGemini38 && "speech" in resp1.second.lowercase()) {
                val fallbackPayload = buildPayload(cleanScript, "", voiceName, callerVoice, useSpeechMetadata = false)
                val resp2 = executePost(apiKey, model, fallbackPayload)
                if (resp2.first !in 200..299) throw GeminiHttpError(resp2.first, resp2.second)
                return@withContext decodeAudio(resp2.second)
            }
            if (resp1.first !in 200..299) throw GeminiHttpError(resp1.first, resp1.second)
            decodeAudio(resp1.second)
        }

    private fun executePost(
        apiKey: String,
        model: String,
        payload: String,
    ): Pair<Int, String> {
        val request =
            Request
                .Builder()
                .url("$baseUrl/models/$model:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
        return http.newCall(request).execute().use { resp -> resp.code to resp.body?.string().orEmpty() }
    }

    /**
     * Never prepends director notes or instructions into `parts[].text` so TTS
     * models can never read the prompt aloud. For Gemini 3.8 TTS, delivery style
     * travels strictly in structured `speechMetadata`.
     */
    private fun buildPayload(
        spokenScript: String,
        directorNote: String,
        voiceName: String,
        callerVoice: String?,
        useSpeechMetadata: Boolean,
    ): String =
        buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    putJsonArray("parts") {
                        if (useSpeechMetadata && callerVoice != null) {
                            val turns = parseSpeakerTurns(spokenScript)
                            if (turns.isNotEmpty()) {
                                turns.forEach { (speaker, line) ->
                                    addJsonObject {
                                        put("text", line)
                                        putJsonObject("speechMetadata") {
                                            put("speaker", speaker)
                                            val style =
                                                if (speaker == "CALLER") {
                                                    "Spontaneous phone caller on late-night radio"
                                                } else {
                                                    directorNote.trim()
                                                }
                                            if (style.isNotBlank()) put("style", style)
                                        }
                                    }
                                }
                            } else {
                                addTextPart(spokenScript, directorNote, useSpeechMetadata)
                            }
                        } else {
                            addTextPart(spokenScript, directorNote, useSpeechMetadata)
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") {
                    if (callerVoice == null) {
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") { put("voiceName", voiceName) }
                        }
                    } else {
                        putJsonObject("multiSpeakerVoiceConfig") {
                            putJsonArray("speakerVoiceConfigs") {
                                addJsonObject {
                                    put("speaker", "DJ")
                                    putJsonObject("voiceConfig") {
                                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", voiceName) }
                                    }
                                }
                                addJsonObject {
                                    put("speaker", "CALLER")
                                    putJsonObject("voiceConfig") {
                                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", callerVoice) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }.toString()

    private fun kotlinx.serialization.json.JsonArrayBuilder.addTextPart(
        text: String,
        directorNote: String,
        useSpeechMetadata: Boolean,
    ) {
        addJsonObject {
            put("text", text)
            val style = directorNote.trim()
            if (useSpeechMetadata && style.isNotBlank()) {
                putJsonObject("speechMetadata") { put("style", style) }
            }
        }
    }

    private fun parseSpeakerTurns(script: String): List<Pair<String, String>> =
        script
            .lines()
            .mapNotNull { raw ->
                val line = raw.trim()
                when {
                    line.startsWith("DJ:", ignoreCase = true) -> "DJ" to line.substringAfter(':').trim()
                    line.startsWith("CALLER:", ignoreCase = true) -> "CALLER" to line.substringAfter(':').trim()
                    else -> null
                }
            }.filter { it.second.isNotBlank() }

    private fun toGemini38Tags(text: String): String =
        text
            .replace("[sighs]", "<sigh>", ignoreCase = true)
            .replace("[chuckles]", "<chuckle>", ignoreCase = true)
            .replace("[laughs]", "<laugh>", ignoreCase = true)
            .replace("[whispers]", "<whisper>", ignoreCase = true)
            .replace("[short pause]", "<short pause>", ignoreCase = true)

    private fun decodeAudio(body: String): TtsAudio {
        val root = json.parseToJsonElement(body).jsonObject
        val parts =
            root["candidates"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject
                ?.get("content")
                ?.jsonObject
                ?.get("parts")
                ?.jsonArray
        val inline =
            parts?.firstNotNullOfOrNull { it.jsonObject["inlineData"]?.jsonObject }
                ?: throw TtsDecodeException("no inlineData in TTS response")
        val mimeType = inline["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val data = inline["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (data.isBlank()) throw TtsDecodeException("empty inlineData payload")
        val bytes =
            runCatching { Base64.getMimeDecoder().decode(data) }
                .getOrElse { throw TtsDecodeException("invalid base64 audio", it) }
        return if ("audio/wav" in mimeType) {
            val wav =
                runCatching { WavCodec.decode(bytes) }
                    .getOrElse { throw TtsDecodeException("corrupt wav audio", it) }
            TtsAudio(shortToFloat(wav.samples), wav.sampleRate)
        } else {
            if (bytes.size < 2) throw TtsDecodeException("empty PCM payload")
            val rate =
                ratePattern
                    .find(mimeType)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull() ?: 24000
            TtsAudio(shortToFloat(pcm16LeToShort(bytes)), rate)
        }
    }

    private fun pcm16LeToShort(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun shortToFloat(samples: ShortArray): FloatArray = FloatArray(samples.size) { samples[it] / 32768f }
}
