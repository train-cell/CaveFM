package com.cavefm.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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
import java.util.concurrent.TimeUnit

class GeminiHttpError(
    val code: Int,
    val body: String,
) : Exception("Gemini HTTP $code: ${body.take(200)}")

/** Seam for ScriptGenerator tests: a fake gateway replaces the real REST client. */
interface LlmGateway {
    suspend fun generate(
        apiKey: String,
        model: String,
        systemInstruction: String,
        userPrompt: String,
    ): String
}

/**
 * OkHttp REST client for Gemini text generation. The API key travels ONLY in
 * the `x-goog-api-key` header — never in the URL query string.
 */
class GeminiLlmClient(
    http: OkHttpClient,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) : LlmGateway {
    private val http: OkHttpClient =
        http
            .newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(
        apiKey: String,
        model: String,
        systemInstruction: String,
        userPrompt: String,
    ): String = generateWithAudio(apiKey, model, systemInstruction, userPrompt, null)

    suspend fun generateWithAudio(
        apiKey: String,
        model: String,
        systemInstruction: String,
        userPrompt: String,
        wav: ByteArray?,
    ): String =
        withContext(Dispatchers.IO) {
            val isGemma = model.lowercase().startsWith("gemma-")
            val effectiveUserPrompt =
                if (isGemma && systemInstruction.isNotBlank()) {
                    "SYSTEM INSTRUCTIONS (follow strictly):\n$systemInstruction\n\nBROADCAST CONTEXT:\n$userPrompt"
                } else {
                    userPrompt
                }
            val payload =
                buildJsonObject {
                    putJsonArray("contents") {
                        addJsonObject {
                            put("role", "user")
                            putJsonArray("parts") {
                                addJsonObject { put("text", effectiveUserPrompt) }
                                if (wav != null) {
                                    addJsonObject {
                                        putJsonObject("inlineData") {
                                            put("mimeType", "audio/wav")
                                            put(
                                                "data",
                                                java.util.Base64
                                                    .getEncoder()
                                                    .encodeToString(wav),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!isGemma && systemInstruction.isNotBlank()) {
                        putJsonObject("systemInstruction") {
                            putJsonArray("parts") { addJsonObject { put("text", systemInstruction) } }
                        }
                    }
                    putJsonObject("generationConfig") {
                        put("temperature", 0.95)
                        put("maxOutputTokens", 1024)
                        if (model.startsWith("gemini-3") || model.startsWith("gemini-4")) {
                            putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
                        } else if (model.startsWith("gemini-2.5")) {
                            putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
                        }
                    }
                }
            val request =
                Request
                    .Builder()
                    .url("$baseUrl/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw GeminiHttpError(resp.code, body)
                val text = extractText(body)
                if (text.isBlank()) throw GeminiHttpError(resp.code, "empty candidates")
                text
            }
        }

    private fun extractText(body: String): String {
        val root = json.parseToJsonElement(body).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: return ""
        return candidates.joinToString("") { candidate ->
            candidate.jsonObject["content"]
                ?.jsonObject
                ?.get("parts")
                ?.jsonArray
                ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                ?.joinToString("")
                .orEmpty()
        }
    }
}
