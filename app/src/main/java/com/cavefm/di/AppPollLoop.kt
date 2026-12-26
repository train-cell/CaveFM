package com.cavefm.di

import com.cavefm.telemetry.TelemetryPersistence
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps [AppContainer] lean by running the 30s health/alert/persistence loop. */
internal object AppPollLoop {
    private const val TELEMETRY_PERSIST_MS = 15 * 60 * 1000L

    fun start(
        container: AppContainer,
        isBtAlert: () -> Boolean,
        onAutoConfirmOutput: () -> Unit,
        onRefreshAlerts: () -> Unit,
    ) {
        container.appScope.launch {
            var lastPersistMonoMs = 0L
            var consecutivePersistFailures = 0
            while (true) {
                container.deviceProbe.poll()
                val health = container.deviceProbe.health.value
                container.telemetry.updateDevice(health)
                val metrics = container.router.metrics()
                container.telemetry.updateKeyMetrics(metrics)
                container.ai.persistRouterState()
                if (isBtAlert() && container.deviceProbe.isBluetoothRouteConfirmed()) {
                    onAutoConfirmOutput()
                }
                onRefreshAlerts()
                val settings = container.settingsRepo.settings.value
                if (settings.webhookEnabled && !settings.offlineStrict) {
                    runCatching {
                        container.webhook.tick(true, container.telemetry.snapshot.value, settings, container.activeAlerts.value)
                    }
                }
                val nowMono = container.clock.monotonicMillis()
                val nowEpoch = container.clock.epochMillis()
                if (lastPersistMonoMs == 0L || nowMono - lastPersistMonoMs >= TELEMETRY_PERSIST_MS) {
                    val ok =
                        TelemetryPersistence.persist(
                            container.db,
                            nowEpoch,
                            health,
                            container.telemetry.snapshot.value.autoPregen.p95,
                            metrics,
                        )
                    if (ok) {
                        lastPersistMonoMs = nowMono
                        consecutivePersistFailures = 0
                        container.telemetry.recordGoodWrite(nowEpoch)
                    } else {
                        consecutivePersistFailures++
                        container.telemetry.recordQueueDrop("samples_write")
                        if (consecutivePersistFailures >= 3) {
                            lastPersistMonoMs = nowMono
                            consecutivePersistFailures = 0
                        }
                    }
                }
                delay(AppContainer.DEVICE_POLL_MS)
            }
        }
    }
}
