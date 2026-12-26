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

    fun exportJson(): String = SettingsTransfer.exportPrivateBackup(_settings.value)

    fun diff(candidate: StationSettings): Map<String, Pair<String, String>> {
        val full = Json { encodeDefaults = true }

        fun fields(s: StationSettings) = full.encodeToJsonElement(StationSettings.serializer(), s) as kotlinx.serialization.json.JsonObject
        val a = fields(settings.value)
        val b = fields(candidate)
        return b.keys.filter { a[it] != b[it] }.associateWith { a[it].toString() to b[it].toString() }
    }

    fun preview(payload: String): StationSettings? = SettingsTransfer.mergePreview(settings.value, payload)

    fun skippedLocalFields(payload: String): List<String> = SettingsTransfer.skippedLocalFields(payload)

    /**
     * FIX-12: shared community preset using explicit allowlist schema [SharedStationPreset].
     * Strips URLs, coordinates, LAN hosts, personal instructions, local sources and opt-in flags.
     */
    fun exportPresetJson(): String = SettingsTransfer.exportSharedPreset(_settings.value)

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
