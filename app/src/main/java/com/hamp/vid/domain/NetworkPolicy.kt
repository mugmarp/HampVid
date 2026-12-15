package com.hamp.vid.domain

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class NetworkPlaybackProfile(
    val initialMaxVideoHeight: Int,
    val maxAudioBitrateBps: Long,
    val estimatedBitrateBps: Long,
    val isMetered: Boolean,
    val isConstrained: Boolean,
    val transportLabel: String
) {
    companion object {
        val UNCONSTRAINED_DEFAULT = NetworkPlaybackProfile(
            initialMaxVideoHeight = 1080,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = 2_500_000L,
            isMetered = false,
            isConstrained = false,
            transportLabel = "standard"
        )
    }
}

object NetworkPolicy {

    fun currentProfile(
        context: Context,
        preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()
    ): NetworkPlaybackProfile {
        val cm = runCatching {
            context.applicationContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return defaultProfile(preferSafeAvc)

        val caps = runCatching {
            cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        }.getOrNull() ?: return NetworkPlaybackProfile(
            initialMaxVideoHeight = 360,
            maxAudioBitrateBps = 72_000L,
            estimatedBitrateBps = 450_000L,
            isMetered = true,
            isConstrained = true,
            transportLabel = "offline_or_unknown"
        )

        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val isMetered = !isUnmetered || cm.isActiveNetworkMetered
        val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val downstreamKbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 } ?: 0

        val transportLabel = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            isCellular -> "cellular"
            else -> "other"
        }

        if (!isValidated || (downstreamKbps in 1..600)) {
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = 360,
                maxAudioBitrateBps = 72_000L,
                estimatedBitrateBps = 400_000L,
                isMetered = isMetered,
                isConstrained = true,
                transportLabel = transportLabel
            )
        }

        if (downstreamKbps in 601..1_800) {
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = 480,
                maxAudioBitrateBps = 135_000L,
                estimatedBitrateBps = 900_000L,
                isMetered = isMetered,
                isConstrained = true,
                transportLabel = transportLabel
            )
        }

        if (isMetered || isCellular) {
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = if (preferSafeAvc) 480 else 720,
                maxAudioBitrateBps = 135_000L,
                estimatedBitrateBps = 1_200_000L,
                isMetered = true,
                isConstrained = true,
                transportLabel = transportLabel
            )
        }

        // Unmetered Wi-Fi / Ethernet: seed a moderate ~1.5 Mbps initial bitrate so DASH starts
        // fast without stalling on throttled Wi-Fi links and ramps up automatically if bandwidth holds.
        val seededBitrate = if (downstreamKbps > 0) {
            (downstreamKbps.toLong() * 500L).coerceIn(1_200_000L, 4_000_000L)
        } else {
            1_800_000L
        }
        return NetworkPlaybackProfile(
            initialMaxVideoHeight = if (preferSafeAvc) 720 else 1080,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = seededBitrate,
            isMetered = false,
            isConstrained = false,
            transportLabel = transportLabel
        )
    }

    private fun defaultProfile(preferSafeAvc: Boolean): NetworkPlaybackProfile =
        NetworkPlaybackProfile(
            initialMaxVideoHeight = if (preferSafeAvc) 720 else 1080,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = 1_800_000L,
            isMetered = false,
            isConstrained = false,
            transportLabel = "standard"
        )
}
