package com.cavefm.data.repo

import com.cavefm.domain.model.AudioSettings
import com.cavefm.domain.model.FormatClockConfig
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.StationSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * FIX-12: Explicit allowlist schema for shareable community presets.
 * Never includes secrets, credentials, stream URLs, coordinates, LAN hosts,
 * personal instructions, local folder URIs, or opt-in/privacy flags.
 */
@Serializable
data class SharedStationPreset(
    val schemaVersion: Int = 1,
    val stationName: String = "Cave FM",
    val frequency: String = "108.8 Underground",
    val language: LanguageMode = LanguageMode.BILINGUAL,
    val timezone: String = "Europe/Athens",
    val edginess: Int = 8,
    val formatClock: FormatClockConfig = FormatClockConfig(),
    val llmModels: List<String> = emptyList(),
    val ttsModels: List<String> = emptyList(),
    val audio: AudioSettings = AudioSettings(),
    val talkoverBedStyle: String = "LOFI_PIANO",
    val activeMoodPreset: String = "UNDERGROUND_PIRATE",
    val freestyle: Boolean = true,
    val voiceBudgetSecPer30Min: Int = 180,
    val outroTalkoverEnabled: Boolean = false,
    val debateEnabled: Boolean = false,
)

/**
 * FIX-11 & FIX-12: Merges ONLY explicitly present JSON keys onto current
 * settings while protecting device-local privacy, opt-in bridges, and source.
 */
internal object SettingsTransfer {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = false
        }
    private val encodeFull = Json { encodeDefaults = true }

    /** Device-local fields that an imported file may NEVER flip or enable. */
    val DEVICE_LOCAL_FIELDS =
        setOf(
            "allowSourceMetadataToAi",
            "localLanAi",
            "lanMetricsEnabled",
            "webhookEnabled",
            "couchRemoteEnabled",
            "automationEnabled",
            "autoStartOnBoot",
            "listeningHistoryEnabled",
            "guestDedicationsEnabled",
            "offlineStrict",
            "icyFallbackEnabled",
            "kioskPrivate",
            "lockScreenHideTitles",
            "onboardingCompleted",
            "musicSource",
            "favoriteSources",
            "voiceProfiles",
            "producerView",
            "shortcutsListener",
            "shortcutsProducer",
        )

    fun exportSharedPreset(current: StationSettings): String {
        val preset =
            SharedStationPreset(
                schemaVersion = 1,
                stationName = current.stationName,
                frequency = current.frequency,
                language = current.language,
                timezone = current.timezone,
                edginess = current.edginess,
                formatClock = current.formatClock,
                llmModels = current.llmModels,
                ttsModels = current.ttsModels,
                audio = current.audio,
                talkoverBedStyle = current.talkoverBedStyle,
                activeMoodPreset = current.activeMoodPreset,
                freestyle = current.freestyle,
                voiceBudgetSecPer30Min = current.voiceBudgetSecPer30Min,
                outroTalkoverEnabled = current.outroTalkoverEnabled,
                debateEnabled = current.debateEnabled,
            )
        return encodeFull.encodeToString(SharedStationPreset.serializer(), preset)
    }

    /**
     * FIX-12: Export private backup excluding credentials, URLs with userinfo/query tokens,
     * and device-bound SAF permissions. Secrets stay exclusively in SecureStorage.
     */
    fun exportPrivateBackup(current: StationSettings): String {
        val sanitized =
            current.copy(
                icyStreamUrl = stripUrlSecrets(current.icyStreamUrl),
                localLanAi = current.localLanAi.copy(baseUrl = stripUrlSecrets(current.localLanAi.baseUrl)),
                favoriteSources =
                    current.favoriteSources.map { fav ->
                        val safeUri = if (fav.uri.startsWith("content://")) "" else stripUrlSecrets(fav.uri)
                        fav.copy(uri = safeUri)
                    },
            )
        return json.encodeToString(StationSettings.serializer(), sanitized)
    }

    /** Strips userinfo (`user:pass@`), query strings (`?ticket=...`), and fragments from URLs. */
    fun stripUrlSecrets(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return runCatching {
            val u = java.net.URI(trimmed)
            val scheme = u.scheme ?: return ""
            val host = u.host ?: return ""
            val port = if (u.port > 0) ":${u.port}" else ""
            val path = u.rawPath.orEmpty()
            "$scheme://$host$port$path"
        }.getOrDefault("")
    }

    /** FIX-11: Lists any keys in [payload] that will remain untouched because they are device-local. */
    fun skippedLocalFields(payload: String): List<String> =
        runCatching {
            json
                .parseToJsonElement(payload)
                .jsonObject.keys
                .filter { it in DEVICE_LOCAL_FIELDS }
                .sorted()
        }.getOrDefault(emptyList())

    /**
     * FIX-11: Applies ONLY present & valid keys from [payload] onto [current].
     * Preserves all device-local privacy, consent, bridge, and source choices.
     */
    fun mergePreview(
        current: StationSettings,
        payload: String,
    ): StationSettings? =
        runCatching {
            require(payload.length in 2..262_144)
            val incoming = json.parseToJsonElement(payload).jsonObject
            val baseObj = encodeFull.encodeToJsonElement(StationSettings.serializer(), current).jsonObject
            val mergedEntries = baseObj.toMutableMap()
            for ((key, value) in incoming) {
                if (key in DEVICE_LOCAL_FIELDS) continue
                if (key !in baseObj) continue
                if (key == "formatClock" || key == "audio") {
                    val baseNested = baseObj[key]?.jsonObject
                    val inNested = runCatching { value.jsonObject }.getOrNull()
                    if (baseNested != null && inNested != null) {
                        val sub = baseNested.toMutableMap()
                        inNested.forEach { (k, v) -> if (k in baseNested) sub[k] = v }
                        mergedEntries[key] = JsonObject(sub)
                    } else {
                        mergedEntries[key] = value
                    }
                } else {
                    mergedEntries[key] = value
                }
            }
            val merged = json.decodeFromJsonElement(StationSettings.serializer(), JsonObject(mergedEntries))
            validate(merged)
            merged
        }.getOrNull()

    fun validate(s: StationSettings) {
        java.time.ZoneId.of(s.timezone)
        require(s.stationName.isNotBlank() && s.lat in -90.0..90.0 && s.lon in -180.0..180.0)
        require(s.rssFeeds.size <= 32 && s.rssFeeds.all { it.startsWith("https://") && java.net.URI(it).host != null })
        require(s.llmModels.isNotEmpty() && s.ttsModels.isNotEmpty())
        require((s.llmModels + s.ttsModels).all { it.isNotBlank() && it.length <= 160 })
        with(s.formatClock) {
            require(pollIntervalSec in 1..120 && minTrackDurationSec in 1..3600)
            require(djBreakMinTracks in 1..djBreakMaxTracks && djBreakMaxTracks in 1..100)
            require(stingerEveryNTracks in 1..100 && skitEveryNTracks in 1..100)
            require(multiSpeakerEveryNBreaks in 1..100 && newsBulletinIntervalMin in 1..1440)
            require(minScriptWords in 1..maxScriptWords && maxScriptWords in 1..500 && maxMultiSpeakerWords in 1..500)
            require(antiRepetitionHistory in 0..100)
        }
        require(s.audio.cacheMaxFiles in 1..500 && s.audio.cacheMaxAgeHours in 1..720)
        require(s.audio.voiceGainDb in -12f..12f && s.audio.bedDuckDb in -60f..0f)
        require(s.voiceBudgetSecPer30Min in 1..1800)
    }
}
