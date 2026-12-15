package com.cavefm.telemetry

import com.cavefm.domain.model.DeviceHealth
import com.cavefm.radio.AssetHealth
import com.cavefm.radio.AssetInspection
import com.cavefm.radio.MusicSourceType

/** Liveness vs Readiness health matrix (`TEL-05`), source-aware for offline setups. */
data class ReadinessState(
    val livenessOk: Boolean,
    val btOutputOk: Boolean,
    val musicSourceOk: Boolean,
    val aiPoolOk: Boolean,
    val fallbackReady: Boolean,
    val summaryReason: String,
)

object ReadinessEvaluator {
    fun evaluate(
        serviceRunning: Boolean,
        outputLost: Boolean,
        btSpeakerName: String?,
        sourceType: MusicSourceType,
        spotifyConnected: Boolean,
        aiAvailable: Boolean,
        fallbackCount: Int,
        lastPollEpochMs: Long,
    ): ReadinessState {
        val musicOk = if (sourceType == MusicSourceType.SPOTIFY) spotifyConnected else true
        val btOk = !outputLost && !btSpeakerName.isNullOrBlank()
        val fallbackOk = fallbackCount > 0
        val reason =
            when {
                !serviceRunning -> "Service stopped"
                outputLost -> "Audio output lost"
                !musicOk -> "Spotify reconnect required"
                !aiAvailable && !fallbackOk -> "No AI keys and no offline fallbacks"
                !aiAvailable -> "AI unavailable — local fallback ready"
                !btOk -> "No Bluetooth speaker detected (device speaker active)"
                lastPollEpochMs <= 0L -> "Waiting for first poll"
                else -> "Ready"
            }
        return ReadinessState(serviceRunning, btOk, musicOk, aiAvailable, fallbackOk, reason)
    }
}

enum class CheckStatus { PASS, WARN, FAIL, UNKNOWN }

enum class DoctorFixAction {
    NONE,
    REQUEST_DOZE,
    OPEN_BT_SETTINGS,
    RECONNECT_SPOTIFY,
    OPEN_VAULT,
    REBUILD_ASSETS,
    CLEAR_CACHE,
    CHECK_CHARGER,
}

data class DoctorCheck(
    val id: String,
    val label: String,
    val status: CheckStatus,
    val detail: String,
    val fixAction: DoctorFixAction = DoctorFixAction.NONE,
)

data class DoctorInput(
    val dozeExempt: Boolean,
    val batteryCapSupported: Boolean,
    val device: DeviceHealth,
    val sourceType: MusicSourceType,
    val spotifyConnected: Boolean,
    val geminiKeyCount: Int,
    val assets: List<AssetInspection>,
)

data class DoctorReport(
    val checks: List<DoctorCheck>,
    val canStartWithLocalOnly: Boolean,
)

/** Interactive Station Doctor & Start Preflight (`TEL-11` / `A21`). */
object StationDoctor {
    fun diagnose(input: DoctorInput): DoctorReport {
        val corruptOrMissing = input.assets.count { it.health != AssetHealth.VALID }
        val validFallbacks = input.assets.count { it.id.startsWith("OFFLINE_FALLBACK") && it.health == AssetHealth.VALID }
        val checks =
            listOf(
                DoctorCheck(
                    id = "doze",
                    label = "Battery / Doze whitelist",
                    status = if (input.dozeExempt) CheckStatus.PASS else CheckStatus.FAIL,
                    detail = if (input.dozeExempt) "Exempt from Doze" else "App restricted by Doze",
                    fixAction = if (input.dozeExempt) DoctorFixAction.NONE else DoctorFixAction.REQUEST_DOZE,
                ),
                DoctorCheck(
                    id = "battery_cap",
                    label = "80% Charge Protection",
                    status = if (input.batteryCapSupported) CheckStatus.PASS else CheckStatus.UNKNOWN,
                    detail =
                        if (input.batteryCapSupported) {
                            "Enabled"
                        } else {
                            "Android does not expose charge limit — verify manually in Device Battery settings"
                        },
                ),
                DoctorCheck(
                    id = "thermal",
                    label = "Battery Temperature",
                    status =
                        when {
                            input.device.batteryTempC < 0f -> CheckStatus.UNKNOWN
                            input.device.batteryTempC >= 42f -> CheckStatus.FAIL
                            input.device.batteryTempC >= 38f -> CheckStatus.WARN
                            else -> CheckStatus.PASS
                        },
                    detail = if (input.device.batteryTempC < 0f) "Unavailable" else "%.1f°C".format(input.device.batteryTempC),
                    fixAction = if (input.device.batteryTempC >= 42f) DoctorFixAction.CHECK_CHARGER else DoctorFixAction.NONE,
                ),
                DoctorCheck(
                    id = "bt",
                    label = "Bluetooth A2DP Speaker",
                    status = if (input.device.btSpeakerName != null) CheckStatus.PASS else CheckStatus.WARN,
                    detail = input.device.btSpeakerName ?: "No Bluetooth speaker connected",
                    fixAction = if (input.device.btSpeakerName == null) DoctorFixAction.OPEN_BT_SETTINGS else DoctorFixAction.NONE,
                ),
                DoctorCheck(
                    id = "source",
                    label = "Music Source (${input.sourceType.name})",
                    status =
                        if (input.sourceType != MusicSourceType.SPOTIFY ||
                            input.spotifyConnected
                        ) {
                            CheckStatus.PASS
                        } else {
                            CheckStatus.FAIL
                        },
                    detail =
                        if (input.sourceType == MusicSourceType.SPOTIFY && !input.spotifyConnected) {
                            "Spotify not connected"
                        } else {
                            "Source ready"
                        },
                    fixAction =
                        if (input.sourceType == MusicSourceType.SPOTIFY && !input.spotifyConnected) {
                            DoctorFixAction.RECONNECT_SPOTIFY
                        } else {
                            DoctorFixAction.NONE
                        },
                ),
                DoctorCheck(
                    id = "ai_keys",
                    label = "AI Key Pool",
                    status = if (input.geminiKeyCount > 0) CheckStatus.PASS else CheckStatus.WARN,
                    detail = "${input.geminiKeyCount} key(s) configured",
                    fixAction = if (input.geminiKeyCount == 0) DoctorFixAction.OPEN_VAULT else DoctorFixAction.NONE,
                ),
                DoctorCheck(
                    id = "assets",
                    label = "Offline Assets Integrity",
                    status = if (corruptOrMissing == 0 && input.assets.isNotEmpty()) CheckStatus.PASS else CheckStatus.FAIL,
                    detail = "${input.assets.size - corruptOrMissing}/${input.assets.size} valid",
                    fixAction =
                        if (corruptOrMissing > 0 ||
                            input.assets.isEmpty()
                        ) {
                            DoctorFixAction.REBUILD_ASSETS
                        } else {
                            DoctorFixAction.NONE
                        },
                ),
                DoctorCheck(
                    id = "disk",
                    label = "Free Storage",
                    status = if (input.device.diskFreeMb >= 500L) CheckStatus.PASS else CheckStatus.FAIL,
                    detail = "${input.device.diskFreeMb} MB free",
                    fixAction = if (input.device.diskFreeMb < 500L) DoctorFixAction.CLEAR_CACHE else DoctorFixAction.NONE,
                ),
            )
        return DoctorReport(checks = checks, canStartWithLocalOnly = validFallbacks > 0)
    }
}
