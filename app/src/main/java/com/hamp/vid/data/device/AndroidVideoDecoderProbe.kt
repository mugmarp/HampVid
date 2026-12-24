package com.hamp.vid.data.device

import android.media.MediaCodecList
import android.os.Build
import com.hamp.vid.domain.MediaSelection

/**
 * Android hardware/emulator video decoder capability probe injected into [MediaSelection]
 * so `domain/` stays pure Kotlin with no Android framework dependencies.
 */
object AndroidVideoDecoderProbe {
    private val cachedRiskyDecoder: Boolean by lazy { computeIsRiskyVideoDecoder() }

    fun isRiskyVideoDecoder(): Boolean = cachedRiskyDecoder

    private fun computeIsRiskyVideoDecoder(): Boolean {
        val fingerprint = listOf(
            Build.FINGERPRINT,
            Build.MODEL,
            Build.MANUFACTURER,
            Build.BRAND,
            Build.BOARD,
            Build.HARDWARE,
            Build.DEVICE
        ).joinToString(" ").lowercase()
        if (MediaSelection.matchesVirtualFingerprint(fingerprint)) return true

        val hasHardwareAvc = runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                val isSoftware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isSoftwareOnly
                } else {
                    info.name.startsWith("OMX.google.", ignoreCase = true) ||
                        info.name.startsWith("c2.android.", ignoreCase = true)
                }
                !info.isEncoder &&
                    info.supportedTypes.any { it.equals("video/avc", ignoreCase = true) } &&
                    !isSoftware
            }
        }.getOrNull()
        return hasHardwareAvc == false
    }
}
