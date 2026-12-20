package com.hamp.vid.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppThemeMode(val key: String, val label: String) {
    SYSTEM("system", "Use system setting"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(key: String?): AppThemeMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SYSTEM
    }
}

interface PlaybackPreferences {
    val autoplayNext: StateFlow<Boolean>
    val backgroundPlayback: StateFlow<Boolean>
    val autoEnterPip: StateFlow<Boolean>
    /** Maximum height for automatic quality selection (0 = unlimited/auto, or 360/480/720/1080). */
    val maxAutoQualityHeight: StateFlow<Int>
    val allowMobileDataDownloads: StateFlow<Boolean>
    val maxWifiDownloads: StateFlow<Int>
    val maxCellularDownloads: StateFlow<Int>
    /** Download speed cap in KB/s (0 = unlimited). */
    val downloadSpeedLimitKbps: StateFlow<Int>
    val dataSaverMode: StateFlow<Boolean>
    val themeMode: StateFlow<AppThemeMode>

    fun setAutoplayNext(enabled: Boolean)
    fun setBackgroundPlayback(enabled: Boolean)
    fun setAutoEnterPip(enabled: Boolean)
    fun setMaxAutoQualityHeight(height: Int)
    fun setAllowMobileDataDownloads(enabled: Boolean)
    fun setMaxWifiDownloads(count: Int)
    fun setMaxCellularDownloads(count: Int)
    fun setDownloadSpeedLimitKbps(kbps: Int)
    fun setDataSaverMode(enabled: Boolean)
    fun setThemeMode(mode: AppThemeMode)

    companion object {
        val MAX_AUTO_QUALITY_OPTIONS = listOf(0, 1080, 720, 480, 360)
        val SPEED_LIMIT_OPTIONS_KBPS = listOf(0, 256, 512, 1024, 2048, 5120)
        const val MIN_CONCURRENT_DOWNLOADS = 1
        const val MAX_CONCURRENT_DOWNLOADS = 4

        fun sanitizeMaxAutoHeight(height: Int): Int =
            if (height in MAX_AUTO_QUALITY_OPTIONS) height else 0

        fun maxAutoHeightLabel(height: Int): String = when (sanitizeMaxAutoHeight(height)) {
            0 -> "Auto (up to 1080p)"
            else -> "${height}p max"
        }

        fun sanitizeConcurrentDownloads(count: Int): Int =
            count.coerceIn(MIN_CONCURRENT_DOWNLOADS, MAX_CONCURRENT_DOWNLOADS)

        fun sanitizeSpeedLimitKbps(kbps: Int): Int =
            if (kbps in SPEED_LIMIT_OPTIONS_KBPS) kbps else 0

        fun speedLimitLabel(kbps: Int): String = when (sanitizeSpeedLimitKbps(kbps)) {
            0 -> "Unlimited"
            256 -> "256 KB/s"
            512 -> "512 KB/s"
            1024 -> "1 MB/s"
            2048 -> "2 MB/s"
            5120 -> "5 MB/s"
            else -> "Unlimited"
        }
    }
}

class SharedPrefsPlaybackPreferences(
    private val prefs: SharedPreferences
) : PlaybackPreferences {
    private val _autoplayNext = MutableStateFlow(
        prefs.getBoolean(KEY_AUTOPLAY_NEXT, true)
    )
    override val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()

    private val _backgroundPlayback = MutableStateFlow(
        prefs.getBoolean(KEY_BACKGROUND_PLAYBACK, true)
    )
    override val backgroundPlayback: StateFlow<Boolean> = _backgroundPlayback.asStateFlow()

    private val _autoEnterPip = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_ENTER_PIP, true)
    )
    override val autoEnterPip: StateFlow<Boolean> = _autoEnterPip.asStateFlow()

    private val _maxAutoQualityHeight = MutableStateFlow(
        PlaybackPreferences.sanitizeMaxAutoHeight(prefs.getInt(KEY_MAX_AUTO_QUALITY_HEIGHT, 0))
    )
    override val maxAutoQualityHeight: StateFlow<Int> = _maxAutoQualityHeight.asStateFlow()

    private val _allowMobileDataDownloads = MutableStateFlow(
        prefs.getBoolean(KEY_ALLOW_MOBILE_DATA_DOWNLOADS, true)
    )
    override val allowMobileDataDownloads: StateFlow<Boolean> = _allowMobileDataDownloads.asStateFlow()

    private val _maxWifiDownloads = MutableStateFlow(
        PlaybackPreferences.sanitizeConcurrentDownloads(prefs.getInt(KEY_MAX_WIFI_DOWNLOADS, 2))
    )
    override val maxWifiDownloads: StateFlow<Int> = _maxWifiDownloads.asStateFlow()

    private val _maxCellularDownloads = MutableStateFlow(
        PlaybackPreferences.sanitizeConcurrentDownloads(prefs.getInt(KEY_MAX_CELLULAR_DOWNLOADS, 1))
    )
    override val maxCellularDownloads: StateFlow<Int> = _maxCellularDownloads.asStateFlow()

    private val _downloadSpeedLimitKbps = MutableStateFlow(
        PlaybackPreferences.sanitizeSpeedLimitKbps(prefs.getInt(KEY_DOWNLOAD_SPEED_LIMIT_KBPS, 0))
    )
    override val downloadSpeedLimitKbps: StateFlow<Int> = _downloadSpeedLimitKbps.asStateFlow()

    private val _dataSaverMode = MutableStateFlow(
        prefs.getBoolean(KEY_DATA_SAVER_MODE, false)
    )
    override val dataSaverMode: StateFlow<Boolean> = _dataSaverMode.asStateFlow()

    private val _themeMode = MutableStateFlow(
        AppThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.key))
    )
    override val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    override fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
        prefs.edit().putBoolean(KEY_AUTOPLAY_NEXT, enabled).apply()
    }

    override fun setBackgroundPlayback(enabled: Boolean) {
        _backgroundPlayback.value = enabled
        prefs.edit().putBoolean(KEY_BACKGROUND_PLAYBACK, enabled).apply()
    }

    override fun setAutoEnterPip(enabled: Boolean) {
        _autoEnterPip.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_ENTER_PIP, enabled).apply()
    }

    override fun setMaxAutoQualityHeight(height: Int) {
        val sanitized = PlaybackPreferences.sanitizeMaxAutoHeight(height)
        _maxAutoQualityHeight.value = sanitized
        prefs.edit().putInt(KEY_MAX_AUTO_QUALITY_HEIGHT, sanitized).apply()
    }

    override fun setAllowMobileDataDownloads(enabled: Boolean) {
        _allowMobileDataDownloads.value = enabled
        prefs.edit().putBoolean(KEY_ALLOW_MOBILE_DATA_DOWNLOADS, enabled).apply()
    }

    override fun setMaxWifiDownloads(count: Int) {
        val sanitized = PlaybackPreferences.sanitizeConcurrentDownloads(count)
        _maxWifiDownloads.value = sanitized
        prefs.edit().putInt(KEY_MAX_WIFI_DOWNLOADS, sanitized).apply()
    }

    override fun setMaxCellularDownloads(count: Int) {
        val sanitized = PlaybackPreferences.sanitizeConcurrentDownloads(count)
        _maxCellularDownloads.value = sanitized
        prefs.edit().putInt(KEY_MAX_CELLULAR_DOWNLOADS, sanitized).apply()
    }

    override fun setDownloadSpeedLimitKbps(kbps: Int) {
        val sanitized = PlaybackPreferences.sanitizeSpeedLimitKbps(kbps)
        _downloadSpeedLimitKbps.value = sanitized
        prefs.edit().putInt(KEY_DOWNLOAD_SPEED_LIMIT_KBPS, sanitized).apply()
    }

    override fun setDataSaverMode(enabled: Boolean) {
        _dataSaverMode.value = enabled
        prefs.edit().putBoolean(KEY_DATA_SAVER_MODE, enabled).apply()
    }

    override fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
    }

    companion object {
        private const val PREFS_NAME = "hampvid_playback_prefs"
        private const val KEY_AUTOPLAY_NEXT = "autoplay_next"
        private const val KEY_BACKGROUND_PLAYBACK = "background_playback"
        private const val KEY_AUTO_ENTER_PIP = "auto_enter_pip"
        private const val KEY_MAX_AUTO_QUALITY_HEIGHT = "max_auto_quality_height"
        private const val KEY_ALLOW_MOBILE_DATA_DOWNLOADS = "allow_mobile_data_downloads"
        private const val KEY_MAX_WIFI_DOWNLOADS = "max_wifi_downloads"
        private const val KEY_MAX_CELLULAR_DOWNLOADS = "max_cellular_downloads"
        private const val KEY_DOWNLOAD_SPEED_LIMIT_KBPS = "download_speed_limit_kbps"
        private const val KEY_DATA_SAVER_MODE = "data_saver_mode"
        private const val KEY_THEME_MODE = "theme_mode"

        fun create(context: Context): SharedPrefsPlaybackPreferences {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return SharedPrefsPlaybackPreferences(sp)
        }
    }
}

class InMemoryPlaybackPreferences(
    initialAutoplayNext: Boolean = true,
    initialBackgroundPlayback: Boolean = true,
    initialAutoEnterPip: Boolean = true,
    initialMaxAutoQualityHeight: Int = 0,
    initialAllowMobileDataDownloads: Boolean = true,
    initialMaxWifiDownloads: Int = 2,
    initialMaxCellularDownloads: Int = 1,
    initialDownloadSpeedLimitKbps: Int = 0,
    initialDataSaverMode: Boolean = false,
    initialThemeMode: AppThemeMode = AppThemeMode.SYSTEM
) : PlaybackPreferences {
    private val _autoplayNext = MutableStateFlow(initialAutoplayNext)
    override val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()

    private val _backgroundPlayback = MutableStateFlow(initialBackgroundPlayback)
    override val backgroundPlayback: StateFlow<Boolean> = _backgroundPlayback.asStateFlow()

    private val _autoEnterPip = MutableStateFlow(initialAutoEnterPip)
    override val autoEnterPip: StateFlow<Boolean> = _autoEnterPip.asStateFlow()

    private val _maxAutoQualityHeight = MutableStateFlow(
        PlaybackPreferences.sanitizeMaxAutoHeight(initialMaxAutoQualityHeight)
    )
    override val maxAutoQualityHeight: StateFlow<Int> = _maxAutoQualityHeight.asStateFlow()

    private val _allowMobileDataDownloads = MutableStateFlow(initialAllowMobileDataDownloads)
    override val allowMobileDataDownloads: StateFlow<Boolean> = _allowMobileDataDownloads.asStateFlow()

    private val _maxWifiDownloads = MutableStateFlow(
        PlaybackPreferences.sanitizeConcurrentDownloads(initialMaxWifiDownloads)
    )
    override val maxWifiDownloads: StateFlow<Int> = _maxWifiDownloads.asStateFlow()

    private val _maxCellularDownloads = MutableStateFlow(
        PlaybackPreferences.sanitizeConcurrentDownloads(initialMaxCellularDownloads)
    )
    override val maxCellularDownloads: StateFlow<Int> = _maxCellularDownloads.asStateFlow()

    private val _downloadSpeedLimitKbps = MutableStateFlow(
        PlaybackPreferences.sanitizeSpeedLimitKbps(initialDownloadSpeedLimitKbps)
    )
    override val downloadSpeedLimitKbps: StateFlow<Int> = _downloadSpeedLimitKbps.asStateFlow()

    private val _dataSaverMode = MutableStateFlow(initialDataSaverMode)
    override val dataSaverMode: StateFlow<Boolean> = _dataSaverMode.asStateFlow()

    private val _themeMode = MutableStateFlow(initialThemeMode)
    override val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    override fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
    }

    override fun setBackgroundPlayback(enabled: Boolean) {
        _backgroundPlayback.value = enabled
    }

    override fun setAutoEnterPip(enabled: Boolean) {
        _autoEnterPip.value = enabled
    }

    override fun setMaxAutoQualityHeight(height: Int) {
        _maxAutoQualityHeight.value = PlaybackPreferences.sanitizeMaxAutoHeight(height)
    }

    override fun setAllowMobileDataDownloads(enabled: Boolean) {
        _allowMobileDataDownloads.value = enabled
    }

    override fun setMaxWifiDownloads(count: Int) {
        _maxWifiDownloads.value = PlaybackPreferences.sanitizeConcurrentDownloads(count)
    }

    override fun setMaxCellularDownloads(count: Int) {
        _maxCellularDownloads.value = PlaybackPreferences.sanitizeConcurrentDownloads(count)
    }

    override fun setDownloadSpeedLimitKbps(kbps: Int) {
        _downloadSpeedLimitKbps.value = PlaybackPreferences.sanitizeSpeedLimitKbps(kbps)
    }

    override fun setDataSaverMode(enabled: Boolean) {
        _dataSaverMode.value = enabled
    }

    override fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
    }
}
