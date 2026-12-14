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
                    .url("$baseUrl/models?pageSize=200")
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
                    detail = if (missing.isEmpty()) "OK (${models.size} models)" else "OK (${models.size} live, ${missing.size} old)",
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

    companion object {
        private val EXCLUDE_LLM =
            listOf(
                "tts",
                "image",
                "embedding",
                "audio",
                "vision",
                "veo",
                "imagen",
                "robotics",
                "computer-use",
                "pro",
                "carbon",
                "argon",
                "neon",
                "live",
                "omni",
            )

        private val FAST_LLM_FIRST =
            listOf(
                "gemini-2.5-flash",
                "gemini-2.5-flash-lite",
                "gemini-3.5-flash-lite",
                "gemini-3.1-flash-lite",
                "gemma-4-31b-it",
            )

        /** Picks every available free-tier-friendly Flash / Hydrogen / Gemma text model in priority order. */
        fun discoverFreeLlmModels(
            available: Set<String>,
            preferredOrder: List<String>,
        ): List<String> {
            val candidates =
                available.filter { id ->
                    val low = id.lowercase()
                    val isFamily = low.startsWith("gemini-") || low.startsWith("gemma-")
                    val isFree = "flash" in low || "hydrogen" in low || low.startsWith("gemma-")
                    isFamily && isFree && EXCLUDE_LLM.none { it in low }
                }
            val fast = FAST_LLM_FIRST.filter { it in candidates }
            val ordered = preferredOrder.filter { it in candidates }
            val extra = candidates.filterNot { it in ordered || it in fast }.sortedDescending()
            return (fast + ordered + extra).distinct()
        }

        /** Picks every available Gemini TTS model in priority order. */
        fun discoverTtsModels(
            available: Set<String>,
            preferredOrder: List<String>,
        ): List<String> {
            val candidates = available.filter { "tts" in it.lowercase() }
            val ordered = preferredOrder.filter { it in available }
            val extra = candidates.filterNot { it in ordered }.sortedDescending()
            return (ordered + extra).distinct()
        }
    }
}
