package com.cavefm.di

import com.cavefm.brain.GeminiRouter
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.StationAlert
import com.cavefm.music.SpotifyAuthManager
import com.cavefm.telemetry.DeviceHealthProbe
import kotlinx.coroutines.flow.MutableStateFlow

/** FIX-14: active alert list rebuilt from device health and provider state. */
internal object AlertsWiring {
    fun refresh(
        health: DeviceHealth,
        btDisconnected: Boolean,
        deviceProbe: DeviceHealthProbe,
        spotifyAuth: SpotifyAuthManager,
        router: GeminiRouter,
        out: MutableStateFlow<List<StationAlert>>,
    ) {
        val alerts =
            buildList {
                if (health.batteryTempC >= 45.0f) {
                    add(StationAlert.ThermalCritical(health.batteryTempC))
                } else if (deviceProbe.isThermalActive()) {
                    add(StationAlert.ThermalWarning(health.batteryTempC))
                }
                if (deviceProbe.isDiskLowActive()) add(StationAlert.DiskLow(health.diskFreeMb))
                if (btDisconnected) add(StationAlert.BluetoothDisconnected)
                if (spotifyAuth.reauthRequired.value) add(StationAlert.SpotifyReauthRequired)
                router.alerts.filterIsInstance<GeminiRouter.StationAlertEvent.KeyInvalid>().forEach {
                    add(StationAlert.KeyInvalid(it.keyId))
                }
            }
        out.value = alerts
    }

    /** NEW-18: Case-insensitive output-category profile lookup; unknown output uses base. */
    fun voiceGainLinear(
        s: com.cavefm.domain.model.StationSettings,
        cat: com.cavefm.domain.model.OutputCategory,
    ): Float {
        val db =
            if (cat == com.cavefm.domain.model.OutputCategory.UNKNOWN) {
                0f
            } else {
                s.voiceProfiles[cat.name.lowercase()] ?: s.voiceProfiles[cat.name] ?: 0f
            }
        return Math.pow(10.0, db.coerceIn(-12f, 12f) / 20.0).toFloat()
    }

    /** NEW-18: Per-output bed duck deviation where music ducking is supported. */
    fun bedDuckDb(
        s: com.cavefm.domain.model.StationSettings,
        cat: com.cavefm.domain.model.OutputCategory,
    ): Float {
        val delta =
            if (cat == com.cavefm.domain.model.OutputCategory.UNKNOWN) {
                0f
            } else {
                s.duckProfiles[cat.name.lowercase()] ?: s.duckProfiles[cat.name] ?: 0f
            }
        return (s.audio.bedDuckDb + delta).coerceIn(-60f, 0f)
    }
}
