package com.hamp.vid.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface PlaybackPreferences {
    val autoplayNext: StateFlow<Boolean>
    val backgroundPlayback: StateFlow<Boolean>
    val autoEnterPip: StateFlow<Boolean>
    /** Maximum height for automatic quality selection (0 = unlimited/auto, or 360/480/720/1080). */
    val maxAutoQualityHeight: StateFlow<Int>
    fun setAutoplayNext(enabled: Boolean)
    fun setBackgroundPlayback(enabled: Boolean)
    fun setAutoEnterPip(enabled: Boolean)
    fun setMaxAutoQualityHeight(height: Int)

    companion object {
        val MAX_AUTO_QUALITY_OPTIONS = listOf(0, 1080, 720, 480, 360)

        fun sanitizeMaxAutoHeight(height: Int): Int =
            if (height in MAX_AUTO_QUALITY_OPTIONS) height else 0

        fun maxAutoHeightLabel(height: Int): String = when (sanitizeMaxAutoHeight(height)) {
            0 -> "Auto (up to 1080p)"
            else -> "${height}p max"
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

    companion object {
        private const val PREFS_NAME = "hampvid_playback_prefs"
        private const val KEY_AUTOPLAY_NEXT = "autoplay_next"
        private const val KEY_BACKGROUND_PLAYBACK = "background_playback"
        private const val KEY_AUTO_ENTER_PIP = "auto_enter_pip"
        private const val KEY_MAX_AUTO_QUALITY_HEIGHT = "max_auto_quality_height"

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
    initialMaxAutoQualityHeight: Int = 0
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
}
