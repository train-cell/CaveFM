package com.cavefm.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.StatFs
import com.cavefm.core.TimeProvider
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.StationAlert
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Raw battery readings; injected in tests, read from the sticky broadcast in prod. */
data class BatterySnapshot(
    val pct: Int,
    val tempC: Float,
    val charging: Boolean,
    val chargingSource: String = if (charging) "AC" else "UNPLUGGED",
)

/**
 * 24/7 Android device hardware safety probe: battery %, temperature (with 2.5 °C
 * hysteresis to avoid alert flapping), disk, cache, memory, Bluetooth A2DP
 * and uptime. Emits [StationAlert.ThermalWarning] at >= 42.0 °C (clears at
 * <= 39.5 °C) and [StationAlert.DiskLow] below 500 MB.
 */
class DeviceHealthProbe(
    private val context: Context,
    private val clock: TimeProvider,
    private val batteryReader: () -> BatterySnapshot? = { readStickyBattery(context) },
    private val thermalWarnC: Float = 42.0f,
    private val diskWarnMb: Long = 500L,
    private val thermalHysteresisC: Float = 2.5f,
) {
    private val _health = MutableStateFlow(DeviceHealth())
    val health: StateFlow<DeviceHealth> = _health.asStateFlow()

    private val _alerts = MutableSharedFlow<StationAlert>(extraBufferCapacity = 8)
    val alerts: SharedFlow<StationAlert> = _alerts.asSharedFlow()

    private var thermalActive = false
    private var thermalCriticalActive = false
    private var diskLowActive = false
    private val startedAtEpochMs = clock.epochMillis()

    @SuppressLint("MissingPermission")
    fun poll() {
        val battery = batteryReader()
        val stat = StatFs(context.filesDir.path)
        val freeMb = stat.availableBytes / (1024L * 1024L)
        val (cacheMb, cacheFiles) = cacheStats()
        val heapMb = (Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().totalMemory()) / (1024L * 1024L)
        val snapshot =
            DeviceHealth(
                batteryPct = battery?.pct ?: -1,
                batteryTempC = battery?.tempC ?: -1f,
                isCharging = battery?.charging ?: false,
                chargingSource = battery?.chargingSource ?: "UNPLUGGED",
                diskFreeMb = freeMb,
                cacheMb = cacheMb,
                cacheFiles = cacheFiles,
                memoryRssMb = heapMb,
                btSpeakerName = btSpeakerName(),
                uptimeSec = ((clock.epochMillis() - startedAtEpochMs) / 1000L).coerceAtLeast(0L),
            )
        _health.value = snapshot
        guardThermal(snapshot.batteryTempC)
        guardDisk(snapshot.diskFreeMb)
    }

    /**
     * Pure thermal hysteresis state machine:
     * triggers at >= [thermalWarnC] and clears only at <= [thermalWarnC] - [thermalHysteresisC].
     */
    fun guardThermal(tempC: Float): Boolean {
        if (tempC < 0f) return thermalActive
        if (!thermalCriticalActive && tempC >= THERMAL_CRITICAL_C) {
            thermalActive = true
            thermalCriticalActive = true
            _alerts.tryEmit(StationAlert.ThermalCritical(tempC))
        } else if (!thermalActive && tempC >= thermalWarnC) {
            thermalActive = true
            _alerts.tryEmit(StationAlert.ThermalWarning(tempC))
        } else if (thermalActive && tempC <= thermalWarnC - thermalHysteresisC) {
            thermalActive = false
            thermalCriticalActive = false
        }
        return thermalActive
    }

    /** Pure disk state machine; warns once when free space drops below the floor. */
    fun guardDisk(freeMb: Long): Boolean {
        val nowActive = freeMb in 0 until diskWarnMb
        if (nowActive && !diskLowActive) {
            _alerts.tryEmit(StationAlert.DiskLow(freeMb))
        }
        diskLowActive = nowActive
        return diskLowActive
    }

    fun isThermalActive(): Boolean = thermalActive

    fun isDiskLowActive(): Boolean = diskLowActive

    private fun cacheStats(): Pair<Long, Int> {
        val breaksDir = File(context.cacheDir, "breaks")
        if (!breaksDir.exists()) return 0L to 0
        val files = breaksDir.walkTopDown().filter { it.isFile }.toList()
        var bytes = 0L
        files.forEach { bytes += it.length() }
        return bytes / (1024L * 1024L) to files.size
    }

    @SuppressLint("MissingPermission")
    private fun btSpeakerName(): String? =
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                }?.productName
                ?.toString()
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

    companion object {
        private const val THERMAL_CRITICAL_C = 45.0f

        fun readStickyBattery(context: Context): BatterySnapshot? {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 1).coerceAtLeast(1)
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val source =
                when {
                    plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "AC"
                    plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "USB"
                    plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "WIRELESS"
                    else -> "UNPLUGGED"
                }
            return BatterySnapshot(
                pct = if (level >= 0) level * 100 / scale else -1,
                tempC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else -1f,
                charging = plugged != 0,
                chargingSource = source,
            )
        }
    }
}
