package com.su.downloader.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.su.downloader.data.model.AppConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkState(
    val connected: Boolean = true,
    val wifi: Boolean = true,
    val metered: Boolean = false,
)

object NetworkPolicy {
    fun canDownload(config: AppConfig, state: NetworkState): Boolean =
        state.connected && (!config.wifiOnly || !state.metered)

    fun blockReason(config: AppConfig, state: NetworkState): String = when {
        !state.connected -> "无网络连接，等待恢复"
        config.wifiOnly && state.metered -> "等待 Wi-Fi 连接"
        else -> ""
    }

    fun shouldWarnMobileData(config: AppConfig, state: NetworkState, estimatedBytes: Long): Boolean =
        !config.wifiOnly && config.mobileDataWarnMb > 0 && state.connected && state.metered &&
            estimatedBytes >= config.mobileDataWarnMb.toLong() * 1024L * 1024L
}

/** One default-network subscription for the lifetime of the application. */
class NetworkMonitor(context: Context) {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var current = manager.activeNetwork
    private val changes = MutableStateFlow(readState(manager.getNetworkCapabilities(current)))
    val state: StateFlow<NetworkState> = changes.asStateFlow()

    private fun readState(caps: NetworkCapabilities?) = NetworkState(
        connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
        wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
        metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
    )

    init {
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                current = network
                // Nougat does not guarantee an initial onCapabilitiesChanged callback.
                if (Build.VERSION.SDK_INT < 26) {
                    changes.value = readState(manager.getNetworkCapabilities(network))
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (network == current) changes.value = readState(caps)
            }

            override fun onLost(network: Network) {
                if (network != current) return
                current = null
                changes.value = readState(null)
            }
        })
    }
}
