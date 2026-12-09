package com.hamp.vid.data.innertube

import org.json.JSONObject

data class InnerTubeClientConfig(
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
    val clientScreen: String? = null,
    val androidSdkVersion: Int? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val isWebLike: Boolean = false,
    val isEmbedded: Boolean = false
)

object InnerTubeConstants {
    const val INNERTUBE_BASE_URL = "https://www.youtube.com/youtubei/v1"

    val IOS = InnerTubeClientConfig(
        clientName = "IOS",
        clientVersion = "20.01.1",
        deviceMake = "Apple",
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
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15",
        isWebLike = true
    )

    val ANDROID_VR = InnerTubeClientConfig(
        clientName = "ANDROID_VR",
        clientVersion = "1.60.19",
        androidSdkVersion = 32,
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        osName = "Android",
        osVersion = "12L",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    )

    val TV_EMBEDDED = InnerTubeClientConfig(
        clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
        clientVersion = "2.0",
        clientScreen = "EMBED",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 5.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/5.0 TV Safari/538.1",
        isWebLike = true,
        isEmbedded = true
    )

    val WEB_EMBEDDED = InnerTubeClientConfig(
        clientName = "WEB_EMBEDDED_PLAYER",
        clientVersion = "1.20241025.01.00",
        clientScreen = "EMBED",
        osName = "Windows",
        osVersion = "10.0",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36",
        isWebLike = true,
        isEmbedded = true
    )

    val WEB = InnerTubeClientConfig(
        clientName = "WEB",
        clientVersion = "2.20241025.01.00",
        osName = "Windows",
        osVersion = "10.0",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36",
        isWebLike = true
    )

    fun clientCode(name: String): String = when (name) {
        "WEB" -> "1"
        "ANDROID" -> "3"
        "IOS" -> "5"
        "ANDROID_VR" -> "28"
        "WEB_EMBEDDED_PLAYER" -> "56"
        "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> "85"
        "VISIONOS" -> "101"
        else -> "3"
    }

    fun buildHeaders(
        config: InnerTubeClientConfig,
        visitorData: String? = null
    ): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("User-Agent", config.userAgent)
        put("X-YouTube-Client-Name", clientCode(config.clientName))
        put("X-YouTube-Client-Version", config.clientVersion)
        put("X-Goog-Api-Format-Version", "2")
        put("Accept-Language", "en-US,en;q=0.9")
        if (!visitorData.isNullOrBlank()) {
            put("X-Goog-Visitor-Id", visitorData)
        }
        if (config.isWebLike) {
            put("Origin", "https://www.youtube.com")
            put("Referer", "https://www.youtube.com/")
        }
    }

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
            config.deviceMake?.let { put("deviceMake", it) }
            config.deviceModel?.let { put("deviceModel", it) }
            config.osName?.let { put("osName", it) }
            config.osVersion?.let { put("osVersion", it) }
            config.clientScreen?.let { put("clientScreen", it) }
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        }
        return JSONObject().apply {
            put("client", client)
            put("user", JSONObject().put("lockedSafetyMode", false))
            put("request", JSONObject().put("useSsl", true))
            if (config.isEmbedded) {
                put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
            }
        }
    }
}
