package com.hamp.vid.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface PlaybackPreferences {
    val autoplayNext: StateFlow<Boolean>
    fun setAutoplayNext(enabled: Boolean)
}

class SharedPrefsPlaybackPreferences(
    private val prefs: SharedPreferences
) : PlaybackPreferences {
    private val _autoplayNext = MutableStateFlow(
        prefs.getBoolean(KEY_AUTOPLAY_NEXT, true)
    )
    override val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()

    override fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
        prefs.edit().putBoolean(KEY_AUTOPLAY_NEXT, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "hampvid_playback_prefs"
        private const val KEY_AUTOPLAY_NEXT = "autoplay_next"

        fun create(context: Context): SharedPrefsPlaybackPreferences {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return SharedPrefsPlaybackPreferences(sp)
        }
    }
}

class InMemoryPlaybackPreferences(
    initialAutoplayNext: Boolean = true
) : PlaybackPreferences {
    private val _autoplayNext = MutableStateFlow(initialAutoplayNext)
    override val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()

    override fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
    }
}
