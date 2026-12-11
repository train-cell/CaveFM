package com.cavefm.data.repo

import com.cavefm.core.KeyValueStore
import com.cavefm.domain.model.StationSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Persistent station configuration. Settings JSON contains zero secrets, so
 * it lives in plain (non-Keystore) storage and is safe to export/import.
 */
class SettingsRepository(
    private val store: KeyValueStore,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = false
        }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<StationSettings> = _settings.asStateFlow()

    fun loadClock(): com.cavefm.radio.FormatClockState =
        runCatching {
            json.decodeFromString(
                com.cavefm.radio.FormatClockState
                    .serializer(),
                store.getString("format_state") ?: "{}",
            )
        }.getOrDefault(com.cavefm.radio.FormatClockState())

    fun saveClock(state: com.cavefm.radio.FormatClockState) =
        store.putString(
            "format_state",
            json.encodeToString(
                com.cavefm.radio.FormatClockState
                    .serializer(),
                state,
            ),
        )

    @Synchronized
    fun update(transform: (StationSettings) -> StationSettings) {
        val next = transform(_settings.value)
        store.putString(KEY_SETTINGS, json.encodeToString(StationSettings.serializer(), next))
        _settings.value = next
    }

    fun exportJson(): String = json.encodeToString(StationSettings.serializer(), _settings.value)

    fun diff(candidate: StationSettings): Map<String, Pair<String, String>> {
        val full = Json { encodeDefaults = true }

        fun fields(s: StationSettings) = full.encodeToJsonElement(StationSettings.serializer(), s) as kotlinx.serialization.json.JsonObject
        val a = fields(settings.value)
        val b = fields(candidate)
        return b.keys.filter { a[it] != b[it] }.associateWith { a[it].toString() to b[it].toString() }
    }

    fun preview(payload: String): StationSettings? =
        runCatching {
            require(payload.length in 2..262144)
            val s = json.decodeFromString(StationSettings.serializer(), payload)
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
            // A station preset cannot redirect stored credentials or opt in to external services.
            val current = settings.value
            s.copy(
                localLanAi = current.localLanAi,
                lanMetricsEnabled = current.lanMetricsEnabled,
                webhookEnabled = current.webhookEnabled,
                couchRemoteEnabled = current.couchRemoteEnabled,
                automationEnabled = current.automationEnabled,
            )
        }.getOrNull()

    fun importJson(payload: String): Boolean {
        val parsed = preview(payload) ?: return false
        update { parsed }
        return true
    }

    private fun load(): StationSettings {
        val raw = store.getString(KEY_SETTINGS) ?: return StationSettings()
        return runCatching {
            json.decodeFromString(StationSettings.serializer(), raw)
        }.getOrDefault(StationSettings())
    }

    companion object {
        const val KEY_SETTINGS = "station_settings_json"
    }
}
