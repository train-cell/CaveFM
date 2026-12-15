package com.cavefm.radio

import com.cavefm.data.repo.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun RadioDirector.runPolling(
    settingsRepo: SettingsRepository,
    telemetry: TelemetrySink?,
    wakeSignal: Channel<Unit>,
) {
    while (true) {
        try {
            pollOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            telemetry?.recordFailure("poll_error")
        }
        val baseSec =
            settingsRepo.settings.value.formatClock.pollIntervalSec
                .coerceAtLeast(1)
        val sleepSec = if (state.value.currentTrack?.isPlaying == true) baseSec else maxOf(baseSec, 15)
        withTimeoutOrNull(sleepSec * 1000L) { wakeSignal.receive() }
    }
}

internal suspend fun <T> optional(block: suspend () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
