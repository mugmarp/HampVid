package com.hamp.vid.domain

data class NetworkPlaybackProfile(
    val initialMaxVideoHeight: Int,
    val maxAudioBitrateBps: Long,
    val estimatedBitrateBps: Long,
    val isMetered: Boolean,
    val isConstrained: Boolean,
    val transportLabel: String,
    val isOffline: Boolean = false,
    val isCaptivePortal: Boolean = false
) {
    companion object {
        val UNCONSTRAINED_DEFAULT = NetworkPlaybackProfile(
            initialMaxVideoHeight = 1080,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = 2_500_000L,
            isMetered = false,
            isConstrained = false,
            transportLabel = "standard",
            isOffline = false,
            isCaptivePortal = false
        )
    }
}

object NetworkPolicy {

    fun resolveProfile(
        hasInternet: Boolean,
        isCaptivePortal: Boolean,
        isUnmeteredCapability: Boolean,
        isActiveNetworkMetered: Boolean,
        isCellular: Boolean,
        isEthernet: Boolean,
        isWifi: Boolean,
        isVpn: Boolean,
        downstreamKbps: Int,
        preferSafeAvc: Boolean
    ): NetworkPlaybackProfile {
        val isMetered = isActiveNetworkMetered || (!isUnmeteredCapability && isCellular)
        val transportLabel = when {
            isVpn && isWifi -> "vpn_wifi"
            isVpn && isEthernet -> "vpn_ethernet"
            isVpn && isCellular -> "vpn_cellular"
            isVpn -> "vpn"
            isEthernet -> "ethernet"
            isWifi -> "wifi"
            isCellular -> "cellular"
            else -> "other"
        }

        // Only constrain to 360p when internet capability is absent, behind a captive portal,
        // or the reported downstream link bandwidth is genuinely narrow (<= 600 kbps).
        // Do NOT require NET_CAPABILITY_VALIDATED because VPNs, private DNS, and ChromeOS/FydeOS
        // virtual NICs frequently omit VALIDATED even on gigabit links.
        if (!hasInternet || isCaptivePortal || (downstreamKbps in 1..600)) {
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = 360,
                maxAudioBitrateBps = 72_000L,
                estimatedBitrateBps = 400_000L,
                isMetered = isMetered,
                isConstrained = true,
                transportLabel = transportLabel,
                isOffline = !hasInternet,
                isCaptivePortal = isCaptivePortal
            )
        }

        if (downstreamKbps in 601..1_800) {
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = 480,
                maxAudioBitrateBps = 135_000L,
                estimatedBitrateBps = 900_000L,
                isMetered = isMetered,
                isConstrained = true,
                transportLabel = transportLabel,
                isOffline = false,
                isCaptivePortal = false
            )
        }

        if (isMetered || isCellular) {
            val unknownCellularSpeed = isCellular && downstreamKbps == 0
            val initialHeight = if (preferSafeAvc || unknownCellularSpeed) 480 else 720
            val estBitrate = if (unknownCellularSpeed) 800_000L else 1_200_000L
            return NetworkPlaybackProfile(
                initialMaxVideoHeight = initialHeight,
                maxAudioBitrateBps = 135_000L,
                estimatedBitrateBps = estBitrate,
                isMetered = true,
                isConstrained = true,
                transportLabel = transportLabel,
                isOffline = false,
                isCaptivePortal = false
            )
        }

        // Unmetered Wi-Fi / Ethernet / VPN over Wi-Fi: quantize seeded bitrate into coarse buckets
        // so minor Android linkDownstreamBandwidthKbps jitter does not emit endless profile changes.
        // Unknown speed (0) or < 5 Mbps starts conservatively at 720p to prevent premature 1080p spikes.
        val unknownOrModerateUnmetered = downstreamKbps < 5_000
        val seededBitrate = when {
            downstreamKbps >= 8_000 -> 3_000_000L
            downstreamKbps >= 5_000 -> 2_000_000L
            downstreamKbps in 1_801..4_999 -> 1_500_000L
            else -> 1_200_000L
        }
        val initialHeight = if (preferSafeAvc || unknownOrModerateUnmetered) 720 else 1080
        return NetworkPlaybackProfile(
            initialMaxVideoHeight = initialHeight,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = seededBitrate,
            isMetered = false,
            isConstrained = false,
            transportLabel = transportLabel,
            isOffline = false,
            isCaptivePortal = false
        )
    }

    fun offlineOrUnknownProfile(): NetworkPlaybackProfile =
        NetworkPlaybackProfile(
            initialMaxVideoHeight = 360,
            maxAudioBitrateBps = 72_000L,
            estimatedBitrateBps = 450_000L,
            isMetered = true,
            isConstrained = true,
            transportLabel = "offline",
            isOffline = true,
            isCaptivePortal = false
        )

    fun defaultProfile(preferSafeAvc: Boolean): NetworkPlaybackProfile =
        NetworkPlaybackProfile(
            initialMaxVideoHeight = if (preferSafeAvc) 720 else 1080,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = 1_800_000L,
            isMetered = false,
            isConstrained = false,
            transportLabel = "standard",
            isOffline = false,
            isCaptivePortal = false
        )
}
