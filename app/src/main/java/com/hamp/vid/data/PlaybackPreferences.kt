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
    fun setAutoplayNext(enabled: Boolean)
    fun setBackgroundPlayback(enabled: Boolean)
    fun setAutoEnterPip(enabled: Boolean)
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

    companion object {
        private const val PREFS_NAME = "hampvid_playback_prefs"
        private const val KEY_AUTOPLAY_NEXT = "autoplay_next"
        private const val KEY_BACKGROUND_PLAYBACK = "background_playback"
        private const val KEY_AUTO_ENTER_PIP = "auto_enter_pip"

        fun create(context: Context): SharedPrefsPlaybackPreferences {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return SharedPrefsPlaybackPreferences(sp)
        }
    }
}

class InMemoryPlaybackPreferences(
    initialAutoplayNext: Boolean = true,
    initialBackgroundPlayback: Boolean = true,
    initialAutoEnterPip: Boolean = true
) : PlaybackPreferences {
    private val _autoplayNext = MutableStateFlow(initialAutoplayNext)
    override val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()

    private val _backgroundPlayback = MutableStateFlow(initialBackgroundPlayback)
    override val backgroundPlayback: StateFlow<Boolean> = _backgroundPlayback.asStateFlow()

    private val _autoEnterPip = MutableStateFlow(initialAutoEnterPip)
    override val autoEnterPip: StateFlow<Boolean> = _autoEnterPip.asStateFlow()

    override fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
    }

    override fun setBackgroundPlayback(enabled: Boolean) {
        _backgroundPlayback.value = enabled
    }

    override fun setAutoEnterPip(enabled: Boolean) {
        _autoEnterPip.value = enabled
    }
}
