package com.hamp.vid.domain

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * App-wide connectivity monitor exposing the latest debounced [NetworkPlaybackProfile]
 * and an explicit [isOffline] flag for UI banners and automatic reconnect behavior.
 */
class NetworkMonitor(
    context: Context,
    scope: CoroutineScope
) {
    private val appContext = context.applicationContext

    val profile: StateFlow<NetworkPlaybackProfile> = NetworkPolicy
        .observeNetworkProfile(appContext, debounceMs = 1_000L)
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = NetworkPolicy.currentProfile(appContext)
        )

    val isOffline: StateFlow<Boolean> = profile
        .map { it.isOffline }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = profile.value.isOffline
        )
}
