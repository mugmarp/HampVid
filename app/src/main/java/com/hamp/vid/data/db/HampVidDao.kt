package com.hamp.vid.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface HampVidDao {
    @Query("SELECT * FROM history ORDER BY lastWatchedAt DESC LIMIT 100")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(item: HistoryEntity)

    @Query("DELETE FROM history")
    suspend fun clearHistory()

    @Query("SELECT * FROM likes ORDER BY likedAt DESC")
    fun observeLikes(): Flow<List<LikedVideoEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLike(item: LikedVideoEntity)

    @Query("DELETE FROM likes WHERE videoId = :videoId")
    suspend fun deleteLike(videoId: String)

    @Query("DELETE FROM likes")
    suspend fun clearLikes()

    @Query("SELECT * FROM saves ORDER BY savedAt DESC")
    fun observeSaves(): Flow<List<SavedVideoEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSave(item: SavedVideoEntity)

    @Query("DELETE FROM saves WHERE videoId = :videoId")
    suspend fun deleteSave(videoId: String)

    @Query("DELETE FROM saves")
    suspend fun clearSaves()

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: String): PlaylistEntity?

    @Query("SELECT * FROM playlist_items ORDER BY position ASC")
    fun observeAllPlaylistItems(): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistItemsForPlaylist(playlistId: String): List<PlaylistItemEntity>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId LIMIT 1")
    suspend fun getPlaylistItem(playlistId: String, videoId: String): PlaylistItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylists(playlists: List<PlaylistEntity>)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("DELETE FROM playlists WHERE source = 'youtube'")
    suspend fun clearRemotePlaylists()

    @Query("DELETE FROM playlists")
    suspend fun clearPlaylists()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addVideoToPlaylist(item: PlaylistItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistItems(items: List<PlaylistItemEntity>)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String)

    @Query("SELECT * FROM subscriptions ORDER BY subscribedAt DESC")
    fun observeSubscriptions(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions WHERE channelId = :channelId LIMIT 1")
    suspend fun getSubscriptionByChannelId(channelId: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptions(subs: List<SubscriptionEntity>)

    @Query("DELETE FROM subscriptions WHERE channelId = :channelId")
    suspend fun deleteSubscription(channelId: String)

    @Query("DELETE FROM subscriptions WHERE source = 'youtube'")
    suspend fun clearRemoteSubscriptions()

    @Query("DELETE FROM subscriptions")
    suspend fun clearSubscriptions()

    @Query("SELECT * FROM video_catalog")
    fun observeVideoCatalog(): Flow<List<VideoCatalogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoCatalog(entry: VideoCatalogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoCatalogList(entries: List<VideoCatalogEntity>)

    @Query("DELETE FROM video_catalog")
    suspend fun clearVideoCatalog()

    @Transaction
    suspend fun replaceRemoteSubscriptions(subs: List<SubscriptionEntity>) {
        clearRemoteSubscriptions()
        if (subs.isNotEmpty()) upsertSubscriptions(subs)
    }

    @Transaction
    suspend fun replaceRemotePlaylists(
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        catalog: List<VideoCatalogEntity>
    ) {
        clearRemotePlaylists()
        if (catalog.isNotEmpty()) upsertVideoCatalogList(catalog)
        if (playlists.isNotEmpty()) upsertPlaylists(playlists)
        if (items.isNotEmpty()) upsertPlaylistItems(items)
    }

    @Transaction
    suspend fun clearRemoteAccountCache() {
        clearRemoteSubscriptions()
        clearRemotePlaylists()
    }

    @Transaction
    suspend fun resetAllLocalData() {
        clearHistory()
        clearLikes()
        clearSaves()
        clearPlaylists()
        clearSubscriptions()
        clearVideoCatalog()
    }
}
