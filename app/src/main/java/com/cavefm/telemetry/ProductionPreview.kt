package com.cavefm.telemetry

import com.cavefm.brain.SynthesisBudgetSnapshot
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.AssetFactory
import com.cavefm.radio.AssetHealth

/**
 * NEW-19: Zero-call production preview shared by Starter Pack wizard and Studio batch builds.
 * Computes exact reusable vs missing clips from local disk/manifest, real [SynthesisBudgetSnapshot]
 * capacity & protected night reserve, provider mode, optional package reduction, and optional cost
 * ONLY when the user provided a unit price.
 */
object ProductionPreview {
    data class Estimate(
        val requested: Int,
        val reusable: Int,
        val newTexts: Int,
        val llmCalls: Int,
        val ttsCalls: Int,
        val budgetRemainingForBatch: Int?,
        val nightReserveCalls: Int,
        val nightReserveProtected: Boolean,
        val budgetAtRisk: Boolean,
        val providerLabel: String,
        val localOnly: Boolean,
        val cost: String,
    )

    fun estimate(
        missing: Int,
        reusable: Int,
        limitLeftSec: Int?,
        nightReserveSec: Int,
        localOnly: Boolean,
        pricePerCall: Float?,
        unit: String,
        providerLabel: String = if (localOnly) "Local LAN / Offline" else "Gemini Cloud",
    ): Estimate {
        val newTexts = missing.coerceAtLeast(0)
        val totalCalls = newTexts * 2
        val cost =
            if (pricePerCall != null && pricePerCall > 0f) {
                "%.2f %s".format(java.util.Locale.US, pricePerCall * totalCalls, unit)
            } else {
                "άγνωστο κόστος"
            }
        return Estimate(
            requested = reusable.coerceAtLeast(0) + newTexts,
            reusable = reusable.coerceAtLeast(0),
            newTexts = newTexts,
            llmCalls = newTexts,
            ttsCalls = newTexts,
            budgetRemainingForBatch = limitLeftSec,
            nightReserveCalls = nightReserveSec,
            nightReserveProtected = nightReserveSec > 0,
            budgetAtRisk = limitLeftSec != null && newTexts > limitLeftSec,
            providerLabel = providerLabel,
            localOnly = localOnly,
            cost = cost,
        )
    }

    /** Zero-call preview directly from local AssetFactory + SynthesisBudgetSnapshot + Settings. */
    fun fromLocalState(
        factory: AssetFactory,
        budget: SynthesisBudgetSnapshot,
        settings: StationSettings,
        hasCloudKeys: Boolean,
        maxClips: Int? = null,
        greek: Boolean = true,
    ): Estimate {
        val inspections = factory.inspectAll()
        val target = if (maxClips != null) inspections.take(maxClips.coerceAtLeast(1)) else inspections
        val valid = target.count { it.health == AssetHealth.VALID }
        val missing = target.size - valid
        val batchAvailable = (budget.dailyLimit - budget.nightReserve - budget.totalUsed).coerceAtLeast(0)
        val lan = settings.localLanAi
        val localOnly = settings.offlineStrict || (lan.enabled && lan.localOnly)
        val provider =
            when {
                settings.offlineStrict -> if (greek) "Αυστηρό offline (μόνο τοπικά)" else "Strict offline (local only)"
                lan.enabled && lan.ttsEnabled && lan.localOnly -> "Local LAN TTS (${lan.ttsModel.ifBlank { "local" }})"
                lan.enabled && lan.ttsEnabled -> "Local LAN + Cloud failover"
                hasCloudKeys -> "Gemini (${settings.ttsModels.firstOrNull() ?: "TTS"})"
                else -> if (greek) "Χωρίς πάροχο TTS (μόνο SFX)" else "No TTS provider (SFX only)"
            }
        return estimate(
            missing = missing,
            reusable = valid,
            limitLeftSec = batchAvailable,
            nightReserveSec = budget.nightReserve,
            localOnly = localOnly,
            pricePerCall = settings.costPerCall,
            unit = settings.costUnit,
            providerLabel = provider,
        )
    }

    fun render(
        e: Estimate,
        greek: Boolean = true,
    ): String =
        buildString {
            if (greek) {
                appendLine("Πάροχος: ${e.providerLabel}")
                appendLine("Ζητούμενα: ${e.requested} · Έτοιμα: ${e.reusable} · Νέα: ${e.newTexts}")
                appendLine("Εκτιμώμενες κλήσεις: LLM ${e.llmCalls} · TTS ${e.ttsCalls}")
                e.budgetRemainingForBatch?.let {
                    appendLine("Διαθέσιμο όριο batch: $it" + if (e.budgetAtRisk) " (κινδυνεύει να εξαντληθεί)" else "")
                }
                appendLine(
                    "Προστατευμένο απόθεμα νύχτας: ${e.nightReserveCalls} (${if (e.nightReserveProtected) "προστατεύεται" else "όχι"})",
                )
                appendLine("Μόνο τοπικό υλικό: ${if (e.localOnly) "ναι" else "όχι"}")
                appendLine("Κόστος: ${e.cost}")
            } else {
                appendLine("Provider: ${e.providerLabel}")
                appendLine("Requested: ${e.requested} · Reusable: ${e.reusable} · New: ${e.newTexts}")
                appendLine("Estimated calls: LLM ${e.llmCalls} · TTS ${e.ttsCalls}")
                e.budgetRemainingForBatch?.let {
                    appendLine("Batch budget left: $it" + if (e.budgetAtRisk) " (limit at risk)" else "")
                }
                appendLine("Night reserve: ${e.nightReserveCalls} (${if (e.nightReserveProtected) "protected" else "none"})")
                appendLine("Local-only material: ${if (e.localOnly) "yes" else "no"}")
                appendLine("Cost: ${if (e.cost == "άγνωστο κόστος") "unknown cost" else e.cost}")
            }
        }
}
