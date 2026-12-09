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

    @Query("SELECT * FROM playlist_items ORDER BY position ASC")
    fun observeAllPlaylistItems(): Flow<List<PlaylistItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("DELETE FROM playlists")
    suspend fun clearPlaylists()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addVideoToPlaylist(item: PlaylistItemEntity)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String)

    @Query("SELECT * FROM subscriptions ORDER BY subscribedAt DESC")
    fun observeSubscriptions(): Flow<List<SubscriptionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE channelId = :channelId")
    suspend fun deleteSubscription(channelId: String)

    @Query("DELETE FROM subscriptions")
    suspend fun clearSubscriptions()

    @Query("SELECT * FROM video_catalog")
    fun observeVideoCatalog(): Flow<List<VideoCatalogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoCatalog(entry: VideoCatalogEntity)

    @Query("DELETE FROM video_catalog")
    suspend fun clearVideoCatalog()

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
