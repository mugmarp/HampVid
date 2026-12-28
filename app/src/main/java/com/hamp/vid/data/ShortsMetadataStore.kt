package com.hamp.vid.data

import android.content.Context
import androidx.core.content.edit
import com.hamp.vid.domain.MediaSelection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure helpers for identifying YouTube Shorts entries without changing Room schema v6.
 */
object ShortsSupport {
    fun isShortEntry(
        videoId: String,
        title: String,
        knownShortIds: Set<String>
    ): Boolean {
        if (videoId.isBlank()) return false
        if (videoId in knownShortIds) return true
        return MediaSelection.isShortCandidate(title = title)
    }

    fun shortsUrl(videoId: String): String = "https://www.youtube.com/shorts/$videoId"
}

interface ShortsMetadataStore {
    val knownShortIds: StateFlow<Set<String>>
    fun markShort(videoId: String)
    fun markShorts(videoIds: Collection<String>)
    fun isKnownShort(videoId: String): Boolean
}

class InMemoryShortsMetadataStore(initial: Set<String> = emptySet()) : ShortsMetadataStore {
    private val _knownShortIds = MutableStateFlow(initial)
    override val knownShortIds: StateFlow<Set<String>> = _knownShortIds.asStateFlow()

    override fun markShort(videoId: String) {
        val clean = videoId.trim()
        if (clean.isEmpty() || clean in _knownShortIds.value) return
        _knownShortIds.value = (_knownShortIds.value + clean).toList().takeLast(MAX_STORED_IDS).toSet()
    }

    override fun markShorts(videoIds: Collection<String>) {
        val additions = videoIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (additions.isEmpty()) return
        val merged = LinkedHashSet<String>(_knownShortIds.value)
        additions.forEach {
            merged.remove(it)
            merged.add(it)
        }
        val capped = if (merged.size > MAX_STORED_IDS) {
            merged.toList().takeLast(MAX_STORED_IDS).toSet()
        } else {
            merged
        }
        if (capped != _knownShortIds.value) {
            _knownShortIds.value = capped
        }
    }

    override fun isKnownShort(videoId: String): Boolean = videoId.trim() in _knownShortIds.value

    companion object {
        const val MAX_STORED_IDS = 500
    }
}

/**
 * Lightweight SharedPreferences-backed registry of known Short videoIds so History
 * and Saved tabs can show Shorts badges and the Saved Shorts cover without altering Room v6.
 */
class SharedPrefsShortsMetadataStore private constructor(
    context: Context
) : ShortsMetadataStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _knownShortIds = MutableStateFlow(loadPersisted())
    override val knownShortIds: StateFlow<Set<String>> = _knownShortIds.asStateFlow()

    override fun markShort(videoId: String) {
        markShorts(listOf(videoId))
    }

    override fun markShorts(videoIds: Collection<String>) {
        val additions = videoIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (additions.isEmpty()) return
        synchronized(lock) {
            val ordered = LinkedHashSet<String>(_knownShortIds.value)
            var changed = false
            for (id in additions) {
                if (id !in ordered) {
                    changed = true
                } else {
                    ordered.remove(id)
                }
                ordered.add(id)
            }
            if (!changed) return
            val capped = ordered.toList().takeLast(InMemoryShortsMetadataStore.MAX_STORED_IDS)
            prefs.edit {
                putString(KEY_SHORT_IDS_CSV, capped.joinToString(","))
            }
            _knownShortIds.value = capped.toSet()
        }
    }

    override fun isKnownShort(videoId: String): Boolean = videoId.trim() in _knownShortIds.value

    private fun loadPersisted(): Set<String> {
        val raw = prefs.getString(KEY_SHORT_IDS_CSV, null).orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .takeLast(InMemoryShortsMetadataStore.MAX_STORED_IDS)
            .toSet()
    }

    companion object {
        private const val PREFS_NAME = "hampvid_shorts_metadata"
        private const val KEY_SHORT_IDS_CSV = "known_short_ids_csv"

        fun create(context: Context): ShortsMetadataStore = SharedPrefsShortsMetadataStore(context)
    }
}
