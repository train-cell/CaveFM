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

    fun update(transform: (StationSettings) -> StationSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        store.putString(KEY_SETTINGS, json.encodeToString(StationSettings.serializer(), next))
    }

    fun exportJson(): String = json.encodeToString(StationSettings.serializer(), _settings.value)

    /** Returns true when the payload parsed and was applied. */
    fun importJson(payload: String): Boolean {
        val parsed =
            runCatching {
                json.decodeFromString(StationSettings.serializer(), payload)
            }.getOrNull() ?: return false
        _settings.value = parsed
        store.putString(KEY_SETTINGS, json.encodeToString(StationSettings.serializer(), parsed))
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
