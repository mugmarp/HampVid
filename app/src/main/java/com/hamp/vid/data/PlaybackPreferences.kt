package com.hamp.vid.data

import android.content.Context
import android.content.SharedPreferences
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSkipBehavior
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

enum class DefaultScreenOrientation(val key: String, val label: String) {
    AUTO("auto", "Auto"),
    PORTRAIT("portrait", "Portrait"),
    LANDSCAPE("landscape", "Landscape");

    companion object {
        fun fromKey(key: String?): DefaultScreenOrientation =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO
    }
}

enum class FeedMode(val key: String, val label: String, val description: String) {
    FOR_YOU("for_you", "For You", "Mostly based on what you watch, like, save, and subscribe to"),
    BALANCED("balanced", "Balanced", "Mix of your interests and fresh topics to discover"),
    EXPLORE("explore", "Explore", "Broad discovery mix with minimal personalization");

    companion object {
        fun fromKey(key: String?): FeedMode =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BALANCED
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
    val defaultOrientation: StateFlow<DefaultScreenOrientation>
    val autoFullscreen: StateFlow<Boolean>
    /** Temporary speed used when pressing and holding on the video player (1.0x..3.0x, default 2.0x). */
    val holdSpeed: StateFlow<Float>
    /** Custom double-tap and transport seek jump interval in seconds (5, 10, 15, 20, 30, or 60). */
    val seekIntervalSeconds: StateFlow<Int>
    /** Keep player overlay controls visible until manually hidden for improved accessibility. */
    val accessibilityPlayerEnabled: StateFlow<Boolean>
    /** Auto-hide delay for player controls in seconds (3, 5, 10, or 30) when accessibility player is off. */
    val controlsTimeoutSeconds: StateFlow<Int>
    val showSearchSuggestions: StateFlow<Boolean>
    val showRelatedContent: StateFlow<Boolean>
    val showSubscriptionBadges: StateFlow<Boolean>
    val sponsorBlockEnabled: StateFlow<Boolean>
    val sponsorBlockBehavior: StateFlow<SponsorSkipBehavior>
    val sponsorBlockCategories: StateFlow<Set<SponsorCategory>>
    val autoCheckUpdates: StateFlow<Boolean>
    val lastUpdateCheckAtMs: StateFlow<Long>
    val lastKnownLatestVersion: StateFlow<String?>
    val gestureTutorialSeen: StateFlow<Boolean>
    val feedMode: StateFlow<FeedMode>
    val feedResetEpochMs: StateFlow<Long>
    val recentSearchQueries: StateFlow<List<String>>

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
    fun setDefaultOrientation(orientation: DefaultScreenOrientation)
    fun setAutoFullscreen(enabled: Boolean)
    fun setHoldSpeed(speed: Float)
    fun setSeekIntervalSeconds(seconds: Int)
    fun setAccessibilityPlayerEnabled(enabled: Boolean)
    fun setControlsTimeoutSeconds(seconds: Int)
    fun setShowSearchSuggestions(enabled: Boolean)
    fun setShowRelatedContent(enabled: Boolean)
    fun setShowSubscriptionBadges(enabled: Boolean)
    fun setSponsorBlockEnabled(enabled: Boolean)
    fun setSponsorBlockBehavior(behavior: SponsorSkipBehavior)
    fun setSponsorBlockCategoryEnabled(category: SponsorCategory, enabled: Boolean)
    fun setAutoCheckUpdates(enabled: Boolean)
    fun setLastUpdateCheck(timestampMs: Long, latestVersion: String?)
    fun setGestureTutorialSeen(seen: Boolean)
    fun setFeedMode(mode: FeedMode)
    fun resetFeedRecommendations(nowMs: Long = System.currentTimeMillis())
    fun recordSearchQuery(query: String)
    fun clearRecentSearchQueries()

    companion object {
        val MAX_AUTO_QUALITY_OPTIONS = listOf(0, 1080, 720, 480, 360)
        val SPEED_LIMIT_OPTIONS_KBPS = listOf(0, 256, 512, 1024, 2048, 5120)
        const val MIN_CONCURRENT_DOWNLOADS = 1
        const val MAX_CONCURRENT_DOWNLOADS = 4
        const val DEFAULT_HOLD_SPEED = 2.0f
        const val MIN_HOLD_SPEED = 1.0f
        const val MAX_HOLD_SPEED = 3.0f
        val HOLD_SPEED_PRESETS = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.25f, 2.5f, 2.75f, 3.0f)
        const val DEFAULT_SEEK_INTERVAL_SECONDS = 10
        val SEEK_INTERVAL_OPTIONS_SECONDS = listOf(5, 10, 15, 20, 30, 60)
        const val DEFAULT_CONTROLS_TIMEOUT_SECONDS = 3
        val CONTROLS_TIMEOUT_OPTIONS_SECONDS = listOf(3, 5, 10, 30)
        const val DATA_SAVER_MAX_HEIGHT = 480

        fun sanitizeSeekIntervalSeconds(seconds: Int): Int =
            if (seconds in SEEK_INTERVAL_OPTIONS_SECONDS) seconds else DEFAULT_SEEK_INTERVAL_SECONDS

        fun sanitizeControlsTimeoutSeconds(seconds: Int): Int =
            if (seconds in CONTROLS_TIMEOUT_OPTIONS_SECONDS) seconds else DEFAULT_CONTROLS_TIMEOUT_SECONDS

        fun formatSecondsLabel(seconds: Int): String = "${seconds}s"

        fun sanitizeHoldSpeed(speed: Float): Float {
            if (!speed.isFinite()) return DEFAULT_HOLD_SPEED
            val rounded = kotlin.math.round(speed * 20f) / 20f
            return rounded.coerceIn(MIN_HOLD_SPEED, MAX_HOLD_SPEED)
        }

        fun formatHoldSpeedLabel(speed: Float): String {
            val sanitized = sanitizeHoldSpeed(speed)
            return if (sanitized == sanitized.toInt().toFloat()) {
                "${sanitized.toInt()}×"
            } else {
                val text = String.format(java.util.Locale.US, "%.2f", sanitized)
                    .trimEnd('0')
                    .trimEnd('.')
                "$text×"
            }
        }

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

    private val _defaultOrientation = MutableStateFlow(
        DefaultScreenOrientation.fromKey(prefs.getString(KEY_DEFAULT_ORIENTATION, DefaultScreenOrientation.AUTO.key))
    )
    override val defaultOrientation: StateFlow<DefaultScreenOrientation> = _defaultOrientation.asStateFlow()

    private val _autoFullscreen = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_FULLSCREEN, false)
    )
    override val autoFullscreen: StateFlow<Boolean> = _autoFullscreen.asStateFlow()

    private val _holdSpeed = MutableStateFlow(
        PlaybackPreferences.sanitizeHoldSpeed(
            prefs.getFloat(KEY_HOLD_SPEED, PlaybackPreferences.DEFAULT_HOLD_SPEED)
        )
    )
    override val holdSpeed: StateFlow<Float> = _holdSpeed.asStateFlow()

    private val _seekIntervalSeconds = MutableStateFlow(
        PlaybackPreferences.sanitizeSeekIntervalSeconds(
            prefs.getInt(KEY_SEEK_INTERVAL_SECONDS, PlaybackPreferences.DEFAULT_SEEK_INTERVAL_SECONDS)
        )
    )
    override val seekIntervalSeconds: StateFlow<Int> = _seekIntervalSeconds.asStateFlow()

    private val _accessibilityPlayerEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_ACCESSIBILITY_PLAYER_ENABLED, false)
    )
    override val accessibilityPlayerEnabled: StateFlow<Boolean> = _accessibilityPlayerEnabled.asStateFlow()

    private val _controlsTimeoutSeconds = MutableStateFlow(
        PlaybackPreferences.sanitizeControlsTimeoutSeconds(
            prefs.getInt(KEY_CONTROLS_TIMEOUT_SECONDS, PlaybackPreferences.DEFAULT_CONTROLS_TIMEOUT_SECONDS)
        )
    )
    override val controlsTimeoutSeconds: StateFlow<Int> = _controlsTimeoutSeconds.asStateFlow()

    private val _showSearchSuggestions = MutableStateFlow(
        prefs.getBoolean(KEY_SHOW_SEARCH_SUGGESTIONS, true)
    )
    override val showSearchSuggestions: StateFlow<Boolean> = _showSearchSuggestions.asStateFlow()

    private val _showRelatedContent = MutableStateFlow(
        prefs.getBoolean(KEY_SHOW_RELATED_CONTENT, true)
    )
    override val showRelatedContent: StateFlow<Boolean> = _showRelatedContent.asStateFlow()

    private val _showSubscriptionBadges = MutableStateFlow(
        prefs.getBoolean(KEY_SHOW_SUBSCRIPTION_BADGES, true)
    )
    override val showSubscriptionBadges: StateFlow<Boolean> = _showSubscriptionBadges.asStateFlow()

    private val _sponsorBlockEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_SPONSOR_BLOCK_ENABLED, false)
    )
    override val sponsorBlockEnabled: StateFlow<Boolean> = _sponsorBlockEnabled.asStateFlow()

    private val _sponsorBlockBehavior = MutableStateFlow(
        SponsorSkipBehavior.fromKey(prefs.getString(KEY_SPONSOR_BLOCK_BEHAVIOR, SponsorSkipBehavior.AUTO_SKIP.key))
    )
    override val sponsorBlockBehavior: StateFlow<SponsorSkipBehavior> = _sponsorBlockBehavior.asStateFlow()

    private val _sponsorBlockCategories = MutableStateFlow(
        SponsorCategory.parseKeySet(prefs.getString(KEY_SPONSOR_BLOCK_CATEGORIES, null))
    )
    override val sponsorBlockCategories: StateFlow<Set<SponsorCategory>> = _sponsorBlockCategories.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true)
    )
    override val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    private val _lastUpdateCheckAtMs = MutableStateFlow(
        prefs.getLong(KEY_LAST_UPDATE_CHECK_AT_MS, 0L)
    )
    override val lastUpdateCheckAtMs: StateFlow<Long> = _lastUpdateCheckAtMs.asStateFlow()

    private val _lastKnownLatestVersion = MutableStateFlow(
        prefs.getString(KEY_LAST_KNOWN_LATEST_VERSION, null)?.takeIf { it.isNotBlank() }
    )
    override val lastKnownLatestVersion: StateFlow<String?> = _lastKnownLatestVersion.asStateFlow()

    private val _gestureTutorialSeen = MutableStateFlow(
        prefs.getBoolean(KEY_GESTURE_TUTORIAL_SEEN, false)
    )
    override val gestureTutorialSeen: StateFlow<Boolean> = _gestureTutorialSeen.asStateFlow()

    private val _feedMode = MutableStateFlow(
        FeedMode.fromKey(prefs.getString(KEY_FEED_MODE, FeedMode.BALANCED.key))
    )
    override val feedMode: StateFlow<FeedMode> = _feedMode.asStateFlow()

    private val _feedResetEpochMs = MutableStateFlow(
        prefs.getLong(KEY_FEED_RESET_EPOCH_MS, 0L)
    )
    override val feedResetEpochMs: StateFlow<Long> = _feedResetEpochMs.asStateFlow()

    private val _recentSearchQueries = MutableStateFlow(
        parseRecentQueries(prefs.getString(KEY_RECENT_SEARCH_QUERIES, null))
    )
    override val recentSearchQueries: StateFlow<List<String>> = _recentSearchQueries.asStateFlow()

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

    override fun setDefaultOrientation(orientation: DefaultScreenOrientation) {
        _defaultOrientation.value = orientation
        prefs.edit().putString(KEY_DEFAULT_ORIENTATION, orientation.key).apply()
    }

    override fun setAutoFullscreen(enabled: Boolean) {
        _autoFullscreen.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_FULLSCREEN, enabled).apply()
    }

    override fun setHoldSpeed(speed: Float) {
        val sanitized = PlaybackPreferences.sanitizeHoldSpeed(speed)
        _holdSpeed.value = sanitized
        prefs.edit().putFloat(KEY_HOLD_SPEED, sanitized).apply()
    }

    override fun setSeekIntervalSeconds(seconds: Int) {
        val sanitized = PlaybackPreferences.sanitizeSeekIntervalSeconds(seconds)
        _seekIntervalSeconds.value = sanitized
        prefs.edit().putInt(KEY_SEEK_INTERVAL_SECONDS, sanitized).apply()
    }

    override fun setAccessibilityPlayerEnabled(enabled: Boolean) {
        _accessibilityPlayerEnabled.value = enabled
        prefs.edit().putBoolean(KEY_ACCESSIBILITY_PLAYER_ENABLED, enabled).apply()
    }

    override fun setControlsTimeoutSeconds(seconds: Int) {
        val sanitized = PlaybackPreferences.sanitizeControlsTimeoutSeconds(seconds)
        _controlsTimeoutSeconds.value = sanitized
        prefs.edit().putInt(KEY_CONTROLS_TIMEOUT_SECONDS, sanitized).apply()
    }

    override fun setShowSearchSuggestions(enabled: Boolean) {
        _showSearchSuggestions.value = enabled
        prefs.edit().putBoolean(KEY_SHOW_SEARCH_SUGGESTIONS, enabled).apply()
    }

    override fun setShowRelatedContent(enabled: Boolean) {
        _showRelatedContent.value = enabled
        prefs.edit().putBoolean(KEY_SHOW_RELATED_CONTENT, enabled).apply()
    }

    override fun setShowSubscriptionBadges(enabled: Boolean) {
        _showSubscriptionBadges.value = enabled
        prefs.edit().putBoolean(KEY_SHOW_SUBSCRIPTION_BADGES, enabled).apply()
    }

    override fun setSponsorBlockEnabled(enabled: Boolean) {
        _sponsorBlockEnabled.value = enabled
        prefs.edit().putBoolean(KEY_SPONSOR_BLOCK_ENABLED, enabled).apply()
    }

    override fun setSponsorBlockBehavior(behavior: SponsorSkipBehavior) {
        _sponsorBlockBehavior.value = behavior
        prefs.edit().putString(KEY_SPONSOR_BLOCK_BEHAVIOR, behavior.key).apply()
    }

    override fun setSponsorBlockCategoryEnabled(category: SponsorCategory, enabled: Boolean) {
        val next = _sponsorBlockCategories.value.toMutableSet()
        if (enabled) next.add(category) else next.remove(category)
        val immutable = next.toSet()
        _sponsorBlockCategories.value = immutable
        prefs.edit().putString(KEY_SPONSOR_BLOCK_CATEGORIES, SponsorCategory.serializeKeySet(immutable)).apply()
    }

    override fun setAutoCheckUpdates(enabled: Boolean) {
        _autoCheckUpdates.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, enabled).apply()
    }

    override fun setLastUpdateCheck(timestampMs: Long, latestVersion: String?) {
        val safeTs = timestampMs.coerceAtLeast(0L)
        val cleanVer = latestVersion?.trim()?.takeIf { it.isNotEmpty() }
        _lastUpdateCheckAtMs.value = safeTs
        _lastKnownLatestVersion.value = cleanVer
        prefs.edit().apply {
            putLong(KEY_LAST_UPDATE_CHECK_AT_MS, safeTs)
            if (cleanVer != null) putString(KEY_LAST_KNOWN_LATEST_VERSION, cleanVer)
            else remove(KEY_LAST_KNOWN_LATEST_VERSION)
        }.apply()
    }

    override fun setGestureTutorialSeen(seen: Boolean) {
        _gestureTutorialSeen.value = seen
        prefs.edit().putBoolean(KEY_GESTURE_TUTORIAL_SEEN, seen).apply()
    }

    override fun setFeedMode(mode: FeedMode) {
        _feedMode.value = mode
        prefs.edit().putString(KEY_FEED_MODE, mode.key).apply()
    }

    override fun resetFeedRecommendations(nowMs: Long) {
        val safeTs = nowMs.coerceAtLeast(0L)
        _feedResetEpochMs.value = safeTs
        _recentSearchQueries.value = emptyList()
        prefs.edit()
            .putLong(KEY_FEED_RESET_EPOCH_MS, safeTs)
            .remove(KEY_RECENT_SEARCH_QUERIES)
            .apply()
    }

    override fun recordSearchQuery(query: String) {
        val clean = query.trim().replace('\n', ' ')
        if (clean.length < 2) return
        val updated = (listOf(clean) + _recentSearchQueries.value.filterNot { it.equals(clean, ignoreCase = true) })
            .take(MAX_RECENT_SEARCH_QUERIES)
        _recentSearchQueries.value = updated
        prefs.edit().putString(KEY_RECENT_SEARCH_QUERIES, updated.joinToString("\n")).apply()
    }

    override fun clearRecentSearchQueries() {
        _recentSearchQueries.value = emptyList()
        prefs.edit().remove(KEY_RECENT_SEARCH_QUERIES).apply()
    }

    private fun parseRecentQueries(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split('\n')
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(java.util.Locale.US) }
            .take(MAX_RECENT_SEARCH_QUERIES)
    }

    companion object {
        private const val PREFS_NAME = "hampvid_playback_prefs"
        private const val MAX_RECENT_SEARCH_QUERIES = 15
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
        private const val KEY_DEFAULT_ORIENTATION = "default_orientation"
        private const val KEY_AUTO_FULLSCREEN = "auto_fullscreen"
        private const val KEY_HOLD_SPEED = "hold_speed"
        private const val KEY_SEEK_INTERVAL_SECONDS = "seek_interval_seconds"
        private const val KEY_ACCESSIBILITY_PLAYER_ENABLED = "accessibility_player_enabled"
        private const val KEY_CONTROLS_TIMEOUT_SECONDS = "controls_timeout_seconds"
        private const val KEY_SHOW_SEARCH_SUGGESTIONS = "show_search_suggestions"
        private const val KEY_SHOW_RELATED_CONTENT = "show_related_content"
        private const val KEY_SHOW_SUBSCRIPTION_BADGES = "show_subscription_badges"
        private const val KEY_SPONSOR_BLOCK_ENABLED = "sponsor_block_enabled"
        private const val KEY_SPONSOR_BLOCK_BEHAVIOR = "sponsor_block_behavior"
        private const val KEY_SPONSOR_BLOCK_CATEGORIES = "sponsor_block_categories"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_LAST_UPDATE_CHECK_AT_MS = "last_update_check_at_ms"
        private const val KEY_LAST_KNOWN_LATEST_VERSION = "last_known_latest_version"
        private const val KEY_GESTURE_TUTORIAL_SEEN = "gesture_tutorial_seen"
        private const val KEY_FEED_MODE = "feed_mode"
        private const val KEY_FEED_RESET_EPOCH_MS = "feed_reset_epoch_ms"
        private const val KEY_RECENT_SEARCH_QUERIES = "recent_search_queries"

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
    initialThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    initialDefaultOrientation: DefaultScreenOrientation = DefaultScreenOrientation.AUTO,
    initialAutoFullscreen: Boolean = false,
    initialHoldSpeed: Float = PlaybackPreferences.DEFAULT_HOLD_SPEED,
    initialSeekIntervalSeconds: Int = PlaybackPreferences.DEFAULT_SEEK_INTERVAL_SECONDS,
    initialAccessibilityPlayerEnabled: Boolean = false,
    initialControlsTimeoutSeconds: Int = PlaybackPreferences.DEFAULT_CONTROLS_TIMEOUT_SECONDS,
    initialShowSearchSuggestions: Boolean = true,
    initialShowRelatedContent: Boolean = true,
    initialShowSubscriptionBadges: Boolean = true,
    initialSponsorBlockEnabled: Boolean = false,
    initialSponsorBlockBehavior: SponsorSkipBehavior = SponsorSkipBehavior.AUTO_SKIP,
    initialSponsorBlockCategories: Set<SponsorCategory> = SponsorCategory.defaultCategories,
    initialAutoCheckUpdates: Boolean = true,
    initialLastUpdateCheckAtMs: Long = 0L,
    initialLastKnownLatestVersion: String? = null,
    initialGestureTutorialSeen: Boolean = false,
    initialFeedMode: FeedMode = FeedMode.BALANCED,
    initialFeedResetEpochMs: Long = 0L,
    initialRecentSearchQueries: List<String> = emptyList()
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

    private val _defaultOrientation = MutableStateFlow(initialDefaultOrientation)
    override val defaultOrientation: StateFlow<DefaultScreenOrientation> = _defaultOrientation.asStateFlow()

    private val _autoFullscreen = MutableStateFlow(initialAutoFullscreen)
    override val autoFullscreen: StateFlow<Boolean> = _autoFullscreen.asStateFlow()

    private val _holdSpeed = MutableStateFlow(PlaybackPreferences.sanitizeHoldSpeed(initialHoldSpeed))
    override val holdSpeed: StateFlow<Float> = _holdSpeed.asStateFlow()

    private val _seekIntervalSeconds = MutableStateFlow(
        PlaybackPreferences.sanitizeSeekIntervalSeconds(initialSeekIntervalSeconds)
    )
    override val seekIntervalSeconds: StateFlow<Int> = _seekIntervalSeconds.asStateFlow()

    private val _accessibilityPlayerEnabled = MutableStateFlow(initialAccessibilityPlayerEnabled)
    override val accessibilityPlayerEnabled: StateFlow<Boolean> = _accessibilityPlayerEnabled.asStateFlow()

    private val _controlsTimeoutSeconds = MutableStateFlow(
        PlaybackPreferences.sanitizeControlsTimeoutSeconds(initialControlsTimeoutSeconds)
    )
    override val controlsTimeoutSeconds: StateFlow<Int> = _controlsTimeoutSeconds.asStateFlow()

    private val _showSearchSuggestions = MutableStateFlow(initialShowSearchSuggestions)
    override val showSearchSuggestions: StateFlow<Boolean> = _showSearchSuggestions.asStateFlow()

    private val _showRelatedContent = MutableStateFlow(initialShowRelatedContent)
    override val showRelatedContent: StateFlow<Boolean> = _showRelatedContent.asStateFlow()

    private val _showSubscriptionBadges = MutableStateFlow(initialShowSubscriptionBadges)
    override val showSubscriptionBadges: StateFlow<Boolean> = _showSubscriptionBadges.asStateFlow()

    private val _sponsorBlockEnabled = MutableStateFlow(initialSponsorBlockEnabled)
    override val sponsorBlockEnabled: StateFlow<Boolean> = _sponsorBlockEnabled.asStateFlow()

    private val _sponsorBlockBehavior = MutableStateFlow(initialSponsorBlockBehavior)
    override val sponsorBlockBehavior: StateFlow<SponsorSkipBehavior> = _sponsorBlockBehavior.asStateFlow()

    private val _sponsorBlockCategories = MutableStateFlow(initialSponsorBlockCategories)
    override val sponsorBlockCategories: StateFlow<Set<SponsorCategory>> = _sponsorBlockCategories.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(initialAutoCheckUpdates)
    override val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    private val _lastUpdateCheckAtMs = MutableStateFlow(initialLastUpdateCheckAtMs)
    override val lastUpdateCheckAtMs: StateFlow<Long> = _lastUpdateCheckAtMs.asStateFlow()

    private val _lastKnownLatestVersion = MutableStateFlow(initialLastKnownLatestVersion)
    override val lastKnownLatestVersion: StateFlow<String?> = _lastKnownLatestVersion.asStateFlow()

    private val _gestureTutorialSeen = MutableStateFlow(initialGestureTutorialSeen)
    override val gestureTutorialSeen: StateFlow<Boolean> = _gestureTutorialSeen.asStateFlow()

    private val _feedMode = MutableStateFlow(initialFeedMode)
    override val feedMode: StateFlow<FeedMode> = _feedMode.asStateFlow()

    private val _feedResetEpochMs = MutableStateFlow(initialFeedResetEpochMs)
    override val feedResetEpochMs: StateFlow<Long> = _feedResetEpochMs.asStateFlow()

    private val _recentSearchQueries = MutableStateFlow(initialRecentSearchQueries)
    override val recentSearchQueries: StateFlow<List<String>> = _recentSearchQueries.asStateFlow()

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

    override fun setDefaultOrientation(orientation: DefaultScreenOrientation) {
        _defaultOrientation.value = orientation
    }

    override fun setAutoFullscreen(enabled: Boolean) {
        _autoFullscreen.value = enabled
    }

    override fun setHoldSpeed(speed: Float) {
        _holdSpeed.value = PlaybackPreferences.sanitizeHoldSpeed(speed)
    }

    override fun setSeekIntervalSeconds(seconds: Int) {
        _seekIntervalSeconds.value = PlaybackPreferences.sanitizeSeekIntervalSeconds(seconds)
    }

    override fun setAccessibilityPlayerEnabled(enabled: Boolean) {
        _accessibilityPlayerEnabled.value = enabled
    }

    override fun setControlsTimeoutSeconds(seconds: Int) {
        _controlsTimeoutSeconds.value = PlaybackPreferences.sanitizeControlsTimeoutSeconds(seconds)
    }

    override fun setShowSearchSuggestions(enabled: Boolean) {
        _showSearchSuggestions.value = enabled
    }

    override fun setShowRelatedContent(enabled: Boolean) {
        _showRelatedContent.value = enabled
    }

    override fun setShowSubscriptionBadges(enabled: Boolean) {
        _showSubscriptionBadges.value = enabled
    }

    override fun setSponsorBlockEnabled(enabled: Boolean) {
        _sponsorBlockEnabled.value = enabled
    }

    override fun setSponsorBlockBehavior(behavior: SponsorSkipBehavior) {
        _sponsorBlockBehavior.value = behavior
    }

    override fun setSponsorBlockCategoryEnabled(category: SponsorCategory, enabled: Boolean) {
        val next = _sponsorBlockCategories.value.toMutableSet()
        if (enabled) next.add(category) else next.remove(category)
        _sponsorBlockCategories.value = next.toSet()
    }

    override fun setAutoCheckUpdates(enabled: Boolean) {
        _autoCheckUpdates.value = enabled
    }

    override fun setLastUpdateCheck(timestampMs: Long, latestVersion: String?) {
        _lastUpdateCheckAtMs.value = timestampMs.coerceAtLeast(0L)
        _lastKnownLatestVersion.value = latestVersion?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun setGestureTutorialSeen(seen: Boolean) {
        _gestureTutorialSeen.value = seen
    }

    override fun setFeedMode(mode: FeedMode) {
        _feedMode.value = mode
    }

    override fun resetFeedRecommendations(nowMs: Long) {
        _feedResetEpochMs.value = nowMs.coerceAtLeast(0L)
        _recentSearchQueries.value = emptyList()
    }

    override fun recordSearchQuery(query: String) {
        val clean = query.trim().replace('\n', ' ')
        if (clean.length < 2) return
        _recentSearchQueries.value = (
            listOf(clean) + _recentSearchQueries.value.filterNot { it.equals(clean, ignoreCase = true) }
            ).take(15)
    }

    override fun clearRecentSearchQueries() {
        _recentSearchQueries.value = emptyList()
    }
}
