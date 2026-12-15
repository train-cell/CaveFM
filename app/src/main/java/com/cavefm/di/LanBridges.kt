package com.cavefm.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.cavefm.remote.CouchRemoteServer
import com.cavefm.telemetry.LanMetricsServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.Inet4Address

/** Only bind the private IPv4 address on the active Wi-Fi network. Revoke pairing on change. */
class LanBridges(
    private val context: Context,
    private val storage: StorageGraph,
    private val metrics: LanMetricsServer,
    private val remote: CouchRemoteServer,
) {
    val address = MutableStateFlow<String?>(null)
    val remoteReady = MutableStateFlow(false)
    val metricsReady = MutableStateFlow(false)

    private fun wifi(): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))return null
        return cm
            .getLinkProperties(network)
            ?.linkAddresses
            ?.map {
                it.address
            }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    }

    suspend fun monitor() {
        try {
            while (true) {
                val s = storage.settingsRepo.settings.value
                val next = if (s.lanMetricsEnabled || s.couchRemoteEnabled)runCatching { wifi() }.getOrNull() else null
                val changed = next != address.value
                if (metrics.isRunning && (changed || !s.lanMetricsEnabled))metrics.stop()
                if (remote.isRunning && (changed || !s.couchRemoteEnabled))remote.stop()
                if (next != null) {
                    if (s.lanMetricsEnabled && !metrics.isRunning) {
                        runCatching {
                            if (storage.secureStorage.lanMetricsToken.isBlank())rotateToken(true)
                            metrics.start(next)
                        }
                    }
                    if (s.couchRemoteEnabled && !remote.isRunning)runCatching { remote.start(next) }
                }
                address.value = next
                remoteReady.value = remote.isRunning
                metricsReady.value = metrics.isRunning
                remote.inbox.expire()
                delay(1500)
            }
        } finally {
            remote.stop()
            metrics.stop()
        }
    }

    fun rotateToken(forMetrics: Boolean) {
        val token =
            java.util.UUID
                .randomUUID()
                .toString()
                .replace("-", "")
        if (forMetrics)storage.secureStorage.lanMetricsToken = token else storage.secureStorage.automationToken = token
        storage.syncRedactorSecrets()
    }
}
