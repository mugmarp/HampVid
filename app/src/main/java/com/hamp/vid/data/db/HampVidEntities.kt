package com.hamp.vid.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val progress: Float,
    val lastWatchedAt: Long
)

@Entity(tableName = "likes")
data class LikedVideoEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val likedAt: Long
)

@Entity(tableName = "dislikes")
data class DislikedVideoEntity(
    @PrimaryKey val videoId: String,
    val dislikedAt: Long
)

@Entity(tableName = "saves")
data class SavedVideoEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val savedAt: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isPrivate: Boolean,
    val createdAt: Long,
    val source: String = SOURCE_LOCAL,
    val remoteId: String? = null,
    val syncedAt: Long? = null
) {
    companion object {
        const val SOURCE_LOCAL = "local"
        const val SOURCE_YOUTUBE = "youtube"
    }
}

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "videoId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["playlistId"])]
)
data class PlaylistItemEntity(
    val playlistId: String,
    val videoId: String,
    val position: Long,
    val remoteItemId: String? = null
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val channelId: String,
    val name: String,
    val thumbnail: String,
    val subscribedAt: Long,
    val source: String = PlaylistEntity.SOURCE_LOCAL,
    val remoteSubscriptionId: String? = null,
    val isLocal: Boolean = source == PlaylistEntity.SOURCE_LOCAL,
    val isRemote: Boolean = source == PlaylistEntity.SOURCE_YOUTUBE
) {
    val isSyncedWithYouTube: Boolean
        get() = isRemote && !remoteSubscriptionId.isNullOrBlank()
}

@Entity(tableName = "video_catalog")
data class VideoCatalogEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val updatedAt: Long
)

@Entity(tableName = "offline_video_extras")
data class OfflineVideoExtrasEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String,
    val channelId: String,
    val thumbnail: String,
    val description: String,
    val publishedAt: String,
    val views: String,
    val likes: String,
    val duration: String?,
    val durationSeconds: Int,
    val commentsJson: String,
    val commentCount: Long?,
    val commentsDisabled: Boolean,
    val captionsJson: String,
    val captionsLang: String?,
    val updatedAt: Long
)

data class PlaylistModel(
    val id: String,
    val name: String,
    val isPrivate: Boolean,
    val createdAt: Long,
    val videoIds: List<String>,
    val source: String = PlaylistEntity.SOURCE_LOCAL,
    val remoteId: String? = null,
    val syncedAt: Long? = null
) {
    val isSyncedWithYouTube: Boolean
        get() = source == PlaylistEntity.SOURCE_YOUTUBE && !remoteId.isNullOrBlank()

    val isLikedVideosSystemPlaylist: Boolean
        get() = id == LIKED_VIDEOS_LOCAL_ID || remoteId == "LL"

    companion object {
        const val LIKED_VIDEOS_LOCAL_ID = "yt-LL"
    }
}

@Entity(tableName = "pending_sync_mutations")
data class PendingSyncMutationEntity(
    @PrimaryKey val key: String,
    val type: String,
    val targetId: String,
    val secondaryId: String? = null,
    val payload: String = "",
    val title: String = "",
    val channel: String = "",
    val thumbnail: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val attempts: Int = 0
) {
    companion object {
        const val TYPE_RATE_VIDEO = "RATE_VIDEO"
        const val TYPE_SUBSCRIBE = "SUBSCRIBE"
        const val TYPE_UNSUBSCRIBE = "UNSUBSCRIBE"
        const val TYPE_ADD_PLAYLIST_ITEM = "ADD_PLAYLIST_ITEM"
        const val TYPE_REMOVE_PLAYLIST_ITEM = "REMOVE_PLAYLIST_ITEM"
        const val TYPE_CLOUD_HISTORY_PROGRESS = "CLOUD_HISTORY_PROGRESS"
    }
}

