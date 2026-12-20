package com.hamp.vid.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class SubscriptionChannelStatus(
    val lastSeenVideoId: String? = null,
    val latestVideoId: String? = null,
    val latestVideoTitle: String? = null,
    val hasNewVideo: Boolean = false,
    val updatedAtMs: Long = 0L
)

interface SubscriptionBadgeTracker {
    val statuses: StateFlow<Map<String, SubscriptionChannelStatus>>

    /**
     * Records a video seen from a channel (e.g. from feed or channel check).
     * If a channel previously had a known [lastSeenVideoId] and [videoId] differs, marks it as having a new upload.
     * If the channel has never been seen before, baselines [lastSeenVideoId] to [videoId] without a false badge.
     */
    fun recordObservedVideo(channelId: String, videoId: String, videoTitle: String? = null)

    /** Marks a specific channel's upload as seen/acknowledged, clearing its badge. */
    fun markChannelSeen(channelId: String, seenVideoId: String? = null)

    /**
     * Records that the user opened [videoId] from [channelId].
     * Only clears an existing unseen badge if [videoId] matches the tracked [SubscriptionChannelStatus.latestVideoId],
     * avoiding overwriting a newer upload when watching an older video.
     */
    fun markVideoWatched(channelId: String, videoId: String)

    /** Marks all tracked channels as seen. */
    fun markAllSeen()

    /** Removes tracking state for an unsubscribed channel. */
    fun removeChannel(channelId: String)

    /** Clears all tracked subscription badges. */
    fun clearAll()
}

class SharedPrefsSubscriptionBadgeTracker(
    private val prefs: SharedPreferences
) : SubscriptionBadgeTracker {
    private val lock = Any()
    private val _statuses = MutableStateFlow(loadStatuses())
    override val statuses: StateFlow<Map<String, SubscriptionChannelStatus>> = _statuses.asStateFlow()

    override fun recordObservedVideo(channelId: String, videoId: String, videoTitle: String?) {
        val cleanChannel = channelId.trim()
        val cleanVideo = videoId.trim()
        if (cleanChannel.isEmpty() || cleanVideo.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val now = System.currentTimeMillis()
            val next = when {
                prev == null || prev.lastSeenVideoId.isNullOrBlank() -> SubscriptionChannelStatus(
                    lastSeenVideoId = cleanVideo,
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() },
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                prev.lastSeenVideoId == cleanVideo -> prev.copy(
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: prev.latestVideoTitle,
                    hasNewVideo = false
                )
                prev.latestVideoId == cleanVideo -> prev
                else -> prev.copy(
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: prev.latestVideoTitle,
                    hasNewVideo = true,
                    updatedAtMs = now
                )
            }
            if (next != prev) {
                mutable[cleanChannel] = next
                _statuses.value = mutable.toMap()
                persistStatuses(mutable)
            }
        }
    }

    override fun markChannelSeen(channelId: String, seenVideoId: String?) {
        val cleanChannel = channelId.trim()
        if (cleanChannel.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val resolvedSeen = seenVideoId?.trim()?.takeIf { it.isNotEmpty() } ?: prev?.latestVideoId ?: prev?.lastSeenVideoId
            val next = SubscriptionChannelStatus(
                lastSeenVideoId = resolvedSeen,
                latestVideoId = resolvedSeen,
                latestVideoTitle = prev?.latestVideoTitle,
                hasNewVideo = false,
                updatedAtMs = System.currentTimeMillis()
            )
            if (next != prev) {
                mutable[cleanChannel] = next
                _statuses.value = mutable.toMap()
                persistStatuses(mutable)
            }
        }
    }

    override fun markVideoWatched(channelId: String, videoId: String) {
        val cleanChannel = channelId.trim()
        val cleanVideo = videoId.trim()
        if (cleanChannel.isEmpty() || cleanVideo.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val now = System.currentTimeMillis()
            val next = when {
                prev == null || prev.lastSeenVideoId.isNullOrBlank() -> SubscriptionChannelStatus(
                    lastSeenVideoId = cleanVideo,
                    latestVideoId = cleanVideo,
                    latestVideoTitle = prev?.latestVideoTitle,
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                prev.latestVideoId == cleanVideo -> prev.copy(
                    lastSeenVideoId = cleanVideo,
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                else -> prev
            }
            if (next != prev) {
                mutable[cleanChannel] = next
                _statuses.value = mutable.toMap()
                persistStatuses(mutable)
            }
        }
    }

    override fun markAllSeen() {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val updated = _statuses.value.mapValues { (_, st) ->
                val seen = st.latestVideoId ?: st.lastSeenVideoId
                st.copy(lastSeenVideoId = seen, latestVideoId = seen, hasNewVideo = false, updatedAtMs = now)
            }
            _statuses.value = updated
            persistStatuses(updated)
        }
    }

    override fun removeChannel(channelId: String) {
        val cleanChannel = channelId.trim()
        if (cleanChannel.isEmpty()) return
        synchronized(lock) {
            if (!_statuses.value.containsKey(cleanChannel)) return
            val mutable = _statuses.value.toMutableMap()
            mutable.remove(cleanChannel)
            _statuses.value = mutable.toMap()
            persistStatuses(mutable)
        }
    }

    override fun clearAll() {
        synchronized(lock) {
            _statuses.value = emptyMap()
            prefs.edit().remove(KEY_STATUSES_JSON).apply()
        }
    }

    private fun loadStatuses(): Map<String, SubscriptionChannelStatus> {
        val raw = prefs.getString(KEY_STATUSES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, SubscriptionChannelStatus>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val channelId = keys.next()
                val obj = root.optJSONObject(channelId) ?: continue
                result[channelId] = SubscriptionChannelStatus(
                    lastSeenVideoId = obj.optString("lastSeenVideoId").takeIf { it.isNotBlank() },
                    latestVideoId = obj.optString("latestVideoId").takeIf { it.isNotBlank() },
                    latestVideoTitle = obj.optString("latestVideoTitle").takeIf { it.isNotBlank() },
                    hasNewVideo = obj.optBoolean("hasNewVideo", false),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L)
                )
            }
            result.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun persistStatuses(map: Map<String, SubscriptionChannelStatus>) {
        val root = JSONObject()
        map.forEach { (channelId, st) ->
            root.put(
                channelId,
                JSONObject().apply {
                    st.lastSeenVideoId?.let { put("lastSeenVideoId", it) }
                    st.latestVideoId?.let { put("latestVideoId", it) }
                    st.latestVideoTitle?.let { put("latestVideoTitle", it) }
                    put("hasNewVideo", st.hasNewVideo)
                    put("updatedAtMs", st.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_STATUSES_JSON, root.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "hampvid_subscription_badges"
        private const val KEY_STATUSES_JSON = "statuses_json"

        fun create(context: Context): SharedPrefsSubscriptionBadgeTracker {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return SharedPrefsSubscriptionBadgeTracker(sp)
        }
    }
}

class InMemorySubscriptionBadgeTracker : SubscriptionBadgeTracker {
    private val lock = Any()
    private val _statuses = MutableStateFlow<Map<String, SubscriptionChannelStatus>>(emptyMap())
    override val statuses: StateFlow<Map<String, SubscriptionChannelStatus>> = _statuses.asStateFlow()

    override fun recordObservedVideo(channelId: String, videoId: String, videoTitle: String?) {
        val cleanChannel = channelId.trim()
        val cleanVideo = videoId.trim()
        if (cleanChannel.isEmpty() || cleanVideo.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val now = System.currentTimeMillis()
            mutable[cleanChannel] = when {
                prev == null || prev.lastSeenVideoId.isNullOrBlank() -> SubscriptionChannelStatus(
                    lastSeenVideoId = cleanVideo,
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() },
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                prev.lastSeenVideoId == cleanVideo -> prev.copy(
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: prev.latestVideoTitle,
                    hasNewVideo = false
                )
                prev.latestVideoId == cleanVideo -> prev
                else -> prev.copy(
                    latestVideoId = cleanVideo,
                    latestVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: prev.latestVideoTitle,
                    hasNewVideo = true,
                    updatedAtMs = now
                )
            }
            _statuses.value = mutable.toMap()
        }
    }

    override fun markChannelSeen(channelId: String, seenVideoId: String?) {
        val cleanChannel = channelId.trim()
        if (cleanChannel.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val seen = seenVideoId?.trim()?.takeIf { it.isNotEmpty() } ?: prev?.latestVideoId ?: prev?.lastSeenVideoId
            mutable[cleanChannel] = SubscriptionChannelStatus(
                lastSeenVideoId = seen,
                latestVideoId = seen,
                latestVideoTitle = prev?.latestVideoTitle,
                hasNewVideo = false,
                updatedAtMs = System.currentTimeMillis()
            )
            _statuses.value = mutable.toMap()
        }
    }

    override fun markVideoWatched(channelId: String, videoId: String) {
        val cleanChannel = channelId.trim()
        val cleanVideo = videoId.trim()
        if (cleanChannel.isEmpty() || cleanVideo.isEmpty()) return
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            val prev = mutable[cleanChannel]
            val now = System.currentTimeMillis()
            val next = when {
                prev == null || prev.lastSeenVideoId.isNullOrBlank() -> SubscriptionChannelStatus(
                    lastSeenVideoId = cleanVideo,
                    latestVideoId = cleanVideo,
                    latestVideoTitle = prev?.latestVideoTitle,
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                prev.latestVideoId == cleanVideo -> prev.copy(
                    lastSeenVideoId = cleanVideo,
                    hasNewVideo = false,
                    updatedAtMs = now
                )
                else -> prev
            }
            if (next != prev) {
                mutable[cleanChannel] = next
                _statuses.value = mutable.toMap()
            }
        }
    }

    override fun markAllSeen() {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            _statuses.value = _statuses.value.mapValues { (_, st) ->
                val seen = st.latestVideoId ?: st.lastSeenVideoId
                st.copy(lastSeenVideoId = seen, latestVideoId = seen, hasNewVideo = false, updatedAtMs = now)
            }
        }
    }

    override fun removeChannel(channelId: String) {
        synchronized(lock) {
            val mutable = _statuses.value.toMutableMap()
            mutable.remove(channelId.trim())
            _statuses.value = mutable.toMap()
        }
    }

    override fun clearAll() {
        synchronized(lock) {
            _statuses.value = emptyMap()
        }
    }
}
