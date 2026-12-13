package com.cavefm.telemetry

import com.cavefm.data.db.RequestEvent

/** Called under the router lock. Avoid IO here, queue the immutable events for persistence. */
class ProviderObserver(
    private val scores: EwmaModelScoreboard,
    private val publish: (RequestEvent) -> Unit,
) {
    private val turns = mutableMapOf<List<String>, Int>()

    fun order(
        models: List<String>,
        excluded: Set<String>,
    ): List<String> {
        val ranked = scores.rankModels(models, excluded)
        if (ranked.size < 2)return ranked
        val turn = turns.getOrDefault(models, 0) + 1
        turns[models] = turn
        if (turn % 10 != 0)return ranked
        val probe = ranked[1 + (turn / 10 - 1) % (ranked.size - 1)]
        return listOf(probe) + ranked.filterNot { it == probe }
    }

    fun accept(
        now: Long,
        key: String,
        model: String,
        code: Int,
        ms: Long?,
        tts: Boolean,
    ) {
        val ok = code in 200..299
        scores.record(key, model, ms ?: if (ok)1000 else 30000, ok)
        publish(
            RequestEvent(
                timeMs = now,
                keyId = key,
                model = model,
                purpose = if (tts)"tts" else "llm",
                outcome = code.toString(),
                latencyMs = ms,
            ),
        )
    }
}
