package com.cavefm.brain

import com.cavefm.audio.dsp.WavCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Opt-in OpenAI-compatible LAN inference config (OFF by default). */
@Serializable
data class LocalLanAiConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val llmModel: String = "",
    val ttsEnabled: Boolean = false,
    val ttsModel: String = "",
    val cloudFailoverEnabled: Boolean = true,
    val localOnly: Boolean = false,
    val connectTimeoutMs: Long = 3_000L,
    val readTimeoutMs: Long = 20_000L,
)

/**
 * OpenAI-compatible `/v1/chat/completions` adapter for local LAN servers.
 * Credentials are strictly scoped to this adapter's [tokenProvider] and never
 * mix with cloud Gemini keys.
 */
class OpenAiCompatLlmProvider(
    http: OkHttpClient,
    private val config: LocalLanAiConfig,
    private val tokenProvider: () -> String = { "" },
    override val id: String = "lan_openai_llm",
) : LlmProvider {
    override val isCloud: Boolean = false
    private val json = Json { ignoreUnknownKeys = true }
    private val client: OkHttpClient =
        http
            .newBuilder()
            .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()

    override suspend fun complete(prompt: LlmPrompt): LlmResult =
        withContext(Dispatchers.IO) {
            val base = config.baseUrl.trimEnd('/')
            if (!config.enabled || base.isBlank()) {
                throw ProviderException(ProviderError.Offline("LAN LLM disabled or unconfigured"))
            }
            val model = config.llmModel.ifBlank { prompt.preferredModel }.ifBlank { "default" }
            val payload =
                buildJsonObject {
                    put("model", model)
                    put("temperature", 0.9)
                    putJsonArray("messages") {
                        addJsonObject {
                            put("role", "system")
                            put("content", prompt.systemInstruction)
                        }
                        addJsonObject {
                            put("role", "user")
                            put("content", prompt.userPrompt)
                        }
                    }
                }.toString()
            val reqBuilder =
                Request
                    .Builder()
                    .url("$base/v1/chat/completions")
                    .post(payload.toRequestBody("application/json".toMediaType()))
            val token = tokenProvider().trim()
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            val start = System.currentTimeMillis()
            val (code, body) =
                try {
                    client.newCall(reqBuilder.build()).execute().use { resp -> resp.code to resp.body?.string().orEmpty() }
                } catch (e: IOException) {
                    throw ProviderException(ProviderError.Offline(e.message ?: "LAN host unreachable"), e)
                }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            if (code !in 200..299) throw ProviderException(classifyHttp(code, body))
            val text =
                runCatching {
                    val root = json.parseToJsonElement(body).jsonObject
                    root["choices"]
                        ?.jsonArray
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("message")
                        ?.jsonObject
                        ?.get("content")
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.trim()
                        .orEmpty()
                }.getOrElse { throw ProviderException(ProviderError.Transient("Malformed LAN JSON"), it) }
            if (text.isBlank()) throw ProviderException(ProviderError.Transient("Empty LAN completion"))
            LlmResult(text = text, model = model, providerId = id, latencyMs = elapsed)
        }
}

/** OpenAI-compatible `/v1/audio/speech` adapter for local LAN TTS engines. */
class OpenAiCompatTtsProvider(
    http: OkHttpClient,
    private val config: LocalLanAiConfig,
    private val tokenProvider: () -> String = { "" },
    override val id: String = "lan_openai_tts",
) : TtsProvider {
    override val isCloud: Boolean = false
    private val client: OkHttpClient =
        http
            .newBuilder()
            .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()

    override suspend fun speak(prompt: TtsPrompt): TtsAudio =
        withContext(Dispatchers.IO) {
            val base = config.baseUrl.trimEnd('/')
            if (!config.enabled || base.isBlank()) {
                throw ProviderException(ProviderError.Offline("LAN TTS disabled or unconfigured"))
            }
            val model = config.ttsModel.ifBlank { prompt.preferredModel }.ifBlank { "tts-1" }
            val payload =
                buildJsonObject {
                    put("model", model)
                    put("input", prompt.script)
                    put("voice", prompt.voiceName)
                    put("response_format", "wav")
                }.toString()
            val reqBuilder =
                Request
                    .Builder()
                    .url("$base/v1/audio/speech")
                    .post(payload.toRequestBody("application/json".toMediaType()))
            val token = tokenProvider().trim()
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            val (code, bytes) =
                try {
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        resp.code to (resp.body?.bytes() ?: ByteArray(0))
                    }
                } catch (e: IOException) {
                    throw ProviderException(ProviderError.Offline(e.message ?: "LAN TTS unreachable"), e)
                }
            if (code !in 200..299) throw ProviderException(classifyHttp(code, bytes.decodeToString()))
            val wav =
                runCatching { WavCodec.decode(bytes) }
                    .getOrElse { throw ProviderException(ProviderError.Transient("Malformed LAN WAV audio"), it) }
            if (wav.samples.isEmpty()) throw ProviderException(ProviderError.Transient("Empty LAN audio"))
            TtsAudio(FloatArray(wav.samples.size) { wav.samples[it] / 32768f }, wav.sampleRate)
        }
}

private fun classifyHttp(
    code: Int,
    body: String,
): ProviderError =
    when (code) {
        401, 403 -> ProviderError.AuthInvalid("HTTP $code")
        404 -> ProviderError.ModelNotFound("HTTP 404")
        429 -> if ("daily" in body.lowercase()) ProviderError.DailyQuota("HTTP 429 daily") else ProviderError.RateLimited("HTTP 429")
        else -> ProviderError.Transient("HTTP $code")
    }
