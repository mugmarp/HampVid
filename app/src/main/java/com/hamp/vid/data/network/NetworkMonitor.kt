package com.hamp.vid.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.NetworkPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Android ConnectivityManager adapter delegating policy decisions to pure-Kotlin [NetworkPolicy].
 */
object AndroidNetworkPolicy {

    fun currentProfile(
        context: Context,
        preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()
    ): NetworkPlaybackProfile {
        val cm = runCatching {
            context.applicationContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return NetworkPolicy.defaultProfile(preferSafeAvc)

        val caps = runCatching {
            cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        }.getOrNull() ?: return NetworkPolicy.offlineOrUnknownProfile()

        return NetworkPolicy.resolveProfile(
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            isCaptivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            isUnmeteredCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)),
            isActiveNetworkMetered = cm.isActiveNetworkMetered,
            isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            isEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            downstreamKbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 } ?: 0,
            preferSafeAvc = preferSafeAvc
        )
    }

    @OptIn(FlowPreview::class)
    fun observeNetworkProfile(
        context: Context,
        preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder(),
        debounceMs: Long = 1_500L
    ): Flow<NetworkPlaybackProfile> = flow {
        var initialEmitted = false
        val upstream = callbackFlow {
            val appContext = context.applicationContext
            val cm = runCatching {
                appContext.getSystemService(ConnectivityManager::class.java)
            }.getOrNull()

            trySend(currentProfile(appContext, preferSafeAvc))
            if (cm == null) {
                awaitClose {}
                return@callbackFlow
            }

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    trySend(currentProfile(appContext, preferSafeAvc))
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    trySend(currentProfile(appContext, preferSafeAvc))
                }

                override fun onLost(network: Network) {
                    trySend(currentProfile(appContext, preferSafeAvc))
                }
            }
            val registered = runCatching {
                cm.registerDefaultNetworkCallback(callback)
                true
            }.getOrDefault(false)

            awaitClose {
                if (registered) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
            .distinctUntilChanged()
            .debounce {
                if (!initialEmitted) {
                    initialEmitted = true
                    0L
                } else {
                    debounceMs
                }
            }
            .distinctUntilChanged()

        upstream.collect { profile ->
            emit(profile)
        }
    }
}

/**
 * App-wide connectivity monitor exposing the latest debounced [NetworkPlaybackProfile]
 * and an explicit [isOffline] flag for UI banners and automatic reconnect behavior.
 */
class NetworkMonitor(
    context: Context,
    scope: CoroutineScope
) {
    private val appContext = context.applicationContext

    val profile: StateFlow<NetworkPlaybackProfile> = AndroidNetworkPolicy
        .observeNetworkProfile(appContext, debounceMs = 1_000L)
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = AndroidNetworkPolicy.currentProfile(appContext)
        )

    val isOffline: StateFlow<Boolean> = profile
        .map { it.isOffline }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = profile.value.isOffline
        )
}
