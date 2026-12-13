package com.cavefm.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** Result of live key verification against `GET /v1beta/models`. */
data class KeyVerifyResult(
    val keyId: String,
    val ok: Boolean,
    val httpCode: Int,
    val availableModels: Set<String> = emptySet(),
    val missingConfiguredModels: List<String> = emptyList(),
    val detail: String = "",
)

/**
 * Verifies each BYOK Gemini key via header-only `x-goog-api-key` against
 * `GET /v1beta/models` and reports which configured LLM/TTS models exist.
 */
class GeminiKeyVerifier(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun verifyKeys(
        keys: List<KeySlot>,
        configuredModels: List<String>,
    ): List<KeyVerifyResult> =
        withContext(Dispatchers.IO) {
            keys.map { slot -> verifyOne(slot, configuredModels) }
        }

    private fun verifyOne(
        slot: KeySlot,
        configuredModels: List<String>,
    ): KeyVerifyResult =
        runCatching {
            val request =
                Request
                    .Builder()
                    .url("$baseUrl/models")
                    .header("x-goog-api-key", slot.apiKey)
                    .get()
                    .build()
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return KeyVerifyResult(
                        keyId = slot.keyId,
                        ok = false,
                        httpCode = resp.code,
                        detail = "HTTP ${resp.code}",
                    )
                }
                val models = parseModelIds(body)
                val missing = configuredModels.filterNot { it in models }
                KeyVerifyResult(
                    keyId = slot.keyId,
                    ok = true,
                    httpCode = resp.code,
                    availableModels = models,
                    missingConfiguredModels = missing,
                    detail = if (missing.isEmpty()) "OK (${models.size} models)" else "OK (${missing.size} missing)",
                )
            }
        }.getOrElse { err ->
            KeyVerifyResult(
                keyId = slot.keyId,
                ok = false,
                httpCode = 0,
                detail = err.message ?: "Network error",
            )
        }

    private fun parseModelIds(body: String): Set<String> =
        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            root["models"]
                ?.jsonArray
                ?.mapNotNull { el ->
                    el.jsonObject["name"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.removePrefix("models/")
                }?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())
}
