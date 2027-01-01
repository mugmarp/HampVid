package com.hamp.vid.data.innertube

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale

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
    val platform: String? = null,
    val isWebLike: Boolean = false,
    val isEmbedded: Boolean = false,
    val originUrl: String? = null,
    val refererUrl: String? = null,
    val diagnosticName: String = clientName
)

object InnerTubeConstants {
    const val INNERTUBE_BASE_URL = "https://www.youtube.com/youtubei/v1"
    const val WATCH_WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36"

    private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val secureRandom = SecureRandom()

    val ANDROID_VR = InnerTubeClientConfig(
        clientName = "ANDROID_VR",
        clientVersion = "1.71.26",
        androidSdkVersion = 32,
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        osName = "Android",
        osVersion = "12L",
        platform = "MOBILE",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    )

    val MWEB = InnerTubeClientConfig(
        clientName = "MWEB",
        clientVersion = "2.20260708.05.00",
        osName = "iOS",
        osVersion = "17.4.1",
        platform = "MOBILE",
        clientScreen = "WATCH",
        userAgent = "Mozilla/5.0 (iPad; CPU OS 17_4_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4.1 Mobile/15E148 Safari/604.1",
        isWebLike = true,
        originUrl = "https://m.youtube.com",
        refererUrl = "https://m.youtube.com/"
    )

    val TVHTML5 = InnerTubeClientConfig(
        clientName = "TVHTML5",
        clientVersion = "7.20260707.07.00",
        clientScreen = "WATCH",
        platform = "TV",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.5) AppleWebKit/538.1 (KHTML, like Gecko) Version/6.5 TV Safari/538.1",
        isWebLike = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/tv"
    )

    val IOS = InnerTubeClientConfig(
        clientName = "IOS",
        clientVersion = "21.26.4",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
        osName = "iPhone",
        osVersion = "18.3.2.22D82",
        platform = "MOBILE",
        clientScreen = "WATCH",
        userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X; en_US)"
    )

    val ANDROID = InnerTubeClientConfig(
        clientName = "ANDROID",
        clientVersion = "21.26.364",
        androidSdkVersion = 35,
        deviceMake = "Google",
        deviceModel = "Pixel 9",
        osName = "Android",
        osVersion = "15",
        platform = "MOBILE",
        clientScreen = "WATCH",
        userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 15; US) gzip"
    )

    val WEB_SAFARI = InnerTubeClientConfig(
        clientName = "WEB",
        clientVersion = "2.20260708.00.00",
        osName = "Macintosh",
        osVersion = "10_15_7",
        platform = "DESKTOP",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Safari/605.1.15",
        isWebLike = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/",
        diagnosticName = "WEB_SAFARI"
    )

    val VISIONOS = InnerTubeClientConfig(
        clientName = "VISIONOS",
        clientVersion = "0.1",
        osName = "visionOS",
        osVersion = "1.0",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15",
        isWebLike = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/"
    )

    val WEB = InnerTubeClientConfig(
        clientName = "WEB",
        clientVersion = "2.20260708.00.00",
        osName = "Windows",
        osVersion = "10.0",
        platform = "DESKTOP",
        userAgent = WATCH_WEB_USER_AGENT,
        isWebLike = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/"
    )

    val TV_SAMSUNG = InnerTubeClientConfig(
        clientName = "TVHTML5",
        clientVersion = "5.20260707",
        osName = "Tizen",
        osVersion = "2.4.0",
        deviceMake = "Samsung",
        deviceModel = "UKS9800",
        platform = "TV",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
        isWebLike = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/tv",
        diagnosticName = "TV_SAMSUNG"
    )

    val WEB_EMBEDDED = InnerTubeClientConfig(
        clientName = "WEB_EMBEDDED_PLAYER",
        clientVersion = "2.20260708.00.00",
        osName = "Macintosh",
        osVersion = "10_15_7",
        platform = "DESKTOP",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.5 Safari/605.1.15,gzip(gfe)",
        isWebLike = true,
        isEmbedded = true,
        originUrl = "https://www.youtube.com",
        refererUrl = "https://www.youtube.com/"
    )

    fun clientCode(name: String): String = when (name) {
        "WEB" -> "1"
        "MWEB" -> "2"
        "ANDROID" -> "3"
        "IOS" -> "5"
        "TVHTML5" -> "7"
        "ANDROID_VR" -> "28"
        "WEB_EMBEDDED_PLAYER" -> "56"
        "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> "85"
        "VISIONOS" -> "101"
        else -> "3"
    }

    fun generateCpn(): String = buildString(16) {
        repeat(16) {
            append(CPN_ALPHABET[secureRandom.nextInt(CPN_ALPHABET.length)])
        }
    }

    fun defaultRegion(): String {
        val country = Locale.getDefault().country
        return if (country.length == 2 && country.all { it.isLetter() }) {
            country.uppercase(Locale.US)
        } else {
            "US"
        }
    }

    fun defaultLanguage(): String {
        val lang = Locale.getDefault().language
        return if (lang.length in 2..3 && lang.all { it.isLetter() }) {
            lang.lowercase(Locale.US)
        } else {
            "en"
        }
    }

    fun buildAcceptLanguage(
        hl: String = defaultLanguage(),
        gl: String = defaultRegion()
    ): String {
        val cleanLang = hl.lowercase(Locale.US).ifBlank { "en" }
        val cleanRegion = gl.uppercase(Locale.US).ifBlank { "US" }
        return if (cleanLang == "en" && cleanRegion == "US") {
            "en-US,en;q=0.9"
        } else {
            "$cleanLang-$cleanRegion,$cleanLang;q=0.9,en-US;q=0.8,en;q=0.7"
        }
    }

    fun buildHeaders(
        config: InnerTubeClientConfig,
        visitorData: String? = null,
        hl: String = defaultLanguage(),
        gl: String = defaultRegion()
    ): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("User-Agent", config.userAgent)
        put("X-YouTube-Client-Name", clientCode(config.clientName))
        put("X-YouTube-Client-Version", config.clientVersion)
        put("X-Goog-Api-Format-Version", "2")
        put("Accept-Language", buildAcceptLanguage(hl, gl))
        if (!visitorData.isNullOrBlank()) {
            put("X-Goog-Visitor-Id", visitorData)
        }
        if (config.isWebLike) {
            put("Origin", config.originUrl ?: "https://www.youtube.com")
            put("Referer", config.refererUrl ?: "https://www.youtube.com/")
        }
    }

    fun buildContext(
        config: InnerTubeClientConfig,
        visitorData: String? = null,
        hl: String = defaultLanguage(),
        gl: String = defaultRegion(),
        embedVideoId: String? = null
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
            config.platform?.let { put("platform", it) }
            config.clientScreen?.let { put("clientScreen", it) }
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        }
        return JSONObject().apply {
            put("client", client)
            put("user", JSONObject().put("lockedSafetyMode", false))
            put("request", JSONObject().apply {
                put("useSsl", true)
                put("internalExperimentFlags", org.json.JSONArray())
                put("consistencyTokenJars", org.json.JSONArray())
            })
            if (config.isEmbedded) {
                val embedReferer = if (!embedVideoId.isNullOrBlank()) {
                    "https://www.youtube.com/watch?v=$embedVideoId"
                } else {
                    "https://www.youtube.com/"
                }
                put("thirdParty", JSONObject().put("embedUrl", embedReferer))
            }
        }
    }
}
