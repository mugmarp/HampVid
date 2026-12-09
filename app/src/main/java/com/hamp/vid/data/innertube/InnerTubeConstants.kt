package com.hamp.vid.data.innertube

import org.json.JSONObject

data class InnerTubeClientConfig(
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
    val clientScreen: String? = null,
    val androidSdkVersion: Int? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null
)

object InnerTubeConstants {
    const val INNERTUBE_BASE_URL = "https://www.youtube.com/youtubei/v1"

    val IOS = InnerTubeClientConfig(
        clientName = "IOS",
        clientVersion = "20.01.1",
        deviceModel = "iPhone16,2",
        osName = "iOS",
        osVersion = "18.1",
        clientScreen = "WATCH",
        userAgent = "com.google.ios.youtube/20.01.1 (iPhone16,2; U; CPU iOS 18_1 like Mac OS X; en_US)"
    )

    val ANDROID = InnerTubeClientConfig(
        clientName = "ANDROID",
        clientVersion = "20.03.36",
        androidSdkVersion = 34,
        osName = "Android",
        osVersion = "14",
        clientScreen = "WATCH",
        userAgent = "com.google.android.youtube/20.03.36 (Linux; U; Android 14; US) gzip"
    )

    val VISIONOS = InnerTubeClientConfig(
        clientName = "VISIONOS",
        clientVersion = "0.1",
        osName = "visionOS",
        osVersion = "1.0",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
    )

    val ANDROID_VR = InnerTubeClientConfig(
        clientName = "ANDROID_VR",
        clientVersion = "1.60.19",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12)"
    )

    val TV_EMBEDDED = InnerTubeClientConfig(
        clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
        clientVersion = "2.0",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 5.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/5.0 TV Safari/538.1"
    )

    val WEB = InnerTubeClientConfig(
        clientName = "WEB",
        clientVersion = "2.20241025.01.00",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"
    )

    fun clientCode(name: String): String = when (name) {
        "WEB" -> "1"
        "ANDROID" -> "3"
        "IOS" -> "5"
        "VISIONOS" -> "101"
        "ANDROID_VR" -> "28"
        "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> "85"
        else -> "3"
    }

    fun buildHeaders(config: InnerTubeClientConfig): Map<String, String> = mapOf(
        "Content-Type" to "application/json",
        "User-Agent" to config.userAgent,
        "X-YouTube-Client-Name" to clientCode(config.clientName),
        "X-YouTube-Client-Version" to config.clientVersion,
        "Accept-Language" to "en-US,en;q=0.9"
    )

    fun buildContext(
        config: InnerTubeClientConfig,
        visitorData: String? = null,
        hl: String = "en",
        gl: String = "US"
    ): JSONObject {
        val client = JSONObject().apply {
            put("hl", hl)
            put("gl", gl)
            put("clientName", config.clientName)
            put("clientVersion", config.clientVersion)
            config.androidSdkVersion?.let { put("androidSdkVersion", it) }
            config.osName?.let { put("osName", it) }
            config.osVersion?.let { put("osVersion", it) }
            config.deviceModel?.let { put("deviceModel", it) }
            config.clientScreen?.let { put("clientScreen", it) }
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        }
        return JSONObject().apply {
            put("client", client)
            put("user", JSONObject().put("lockedSafetyMode", false))
            put("request", JSONObject().put("useSsl", true))
        }
    }
}
