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

    @Query("SELECT * FROM history ORDER BY lastWatchedAt DESC LIMIT 100")
    suspend fun getHistoryOnce(): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE videoId = :videoId LIMIT 1")
    suspend fun getHistoryByVideoId(videoId: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(item: HistoryEntity)

    @Query("DELETE FROM history WHERE videoId NOT IN (SELECT videoId FROM history ORDER BY lastWatchedAt DESC LIMIT :keepLimit)")
    suspend fun pruneHistory(keepLimit: Int = 100)

    @Query("DELETE FROM history WHERE videoId = :videoId")
    suspend fun deleteHistoryItem(videoId: String): Int

    @Query("DELETE FROM history")
    suspend fun clearHistory()

    @Query("SELECT * FROM likes ORDER BY likedAt DESC")
    fun observeLikes(): Flow<List<LikedVideoEntity>>

    @Query("SELECT * FROM likes")
    suspend fun getLikesOnce(): List<LikedVideoEntity>

    @Query("SELECT * FROM likes WHERE videoId = :videoId LIMIT 1")
    suspend fun getLikeByVideoId(videoId: String): LikedVideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLike(item: LikedVideoEntity)

    @Query("DELETE FROM likes WHERE videoId = :videoId")
    suspend fun deleteLike(videoId: String)

    @Query("DELETE FROM likes")
    suspend fun clearLikes()

    @Query("SELECT * FROM dislikes ORDER BY dislikedAt DESC")
    fun observeDislikes(): Flow<List<DislikedVideoEntity>>

    @Query("SELECT * FROM dislikes")
    suspend fun getDislikesOnce(): List<DislikedVideoEntity>

    @Query("SELECT * FROM dislikes WHERE videoId = :videoId LIMIT 1")
    suspend fun getDislikeByVideoId(videoId: String): DislikedVideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDislike(item: DislikedVideoEntity)

    @Query("DELETE FROM dislikes WHERE videoId = :videoId")
    suspend fun deleteDislike(videoId: String)

    @Query("DELETE FROM dislikes")
    suspend fun clearDislikes()

    @Query("SELECT * FROM saves ORDER BY savedAt DESC")
    fun observeSaves(): Flow<List<SavedVideoEntity>>

    @Query("SELECT * FROM saves")
    suspend fun getSavesOnce(): List<SavedVideoEntity>

    @Query("SELECT * FROM saves WHERE videoId = :videoId LIMIT 1")
    suspend fun getSaveByVideoId(videoId: String): SavedVideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSave(item: SavedVideoEntity)

    @Query("DELETE FROM saves WHERE videoId = :videoId")
    suspend fun deleteSave(videoId: String)

    @Query("DELETE FROM saves")
    suspend fun clearSaves()

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists")
    suspend fun getPlaylistsOnce(): List<PlaylistEntity>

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

    @Query("UPDATE playlists SET name = :name, isPrivate = :isPrivate, source = :source, remoteId = :remoteId, syncedAt = :syncedAt WHERE id = :playlistId")
    suspend fun updatePlaylistMetadata(
        playlistId: String,
        name: String,
        isPrivate: Boolean,
        source: String,
        remoteId: String?,
        syncedAt: Long?
    )

    @Query("UPDATE playlists SET remoteId = :remoteId, syncedAt = :syncedAt WHERE id = :playlistId")
    suspend fun setPlaylistRemoteId(playlistId: String, remoteId: String, syncedAt: Long)

    @Query("UPDATE playlists SET remoteId = NULL, syncedAt = NULL WHERE source = 'local' AND remoteId IS NOT NULL")
    suspend fun clearPartialLocalPlaylistRemoteIds()

    @Query("UPDATE playlist_items SET remoteItemId = NULL WHERE playlistId IN (SELECT id FROM playlists WHERE source = 'local')")
    suspend fun clearPartialLocalPlaylistItemRemoteIds()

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

    @Query("UPDATE playlist_items SET remoteItemId = :remoteItemId WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun setPlaylistItemRemoteId(playlistId: String, videoId: String, remoteItemId: String)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String)

    @Query("SELECT * FROM subscriptions ORDER BY subscribedAt DESC")
    fun observeSubscriptions(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions")
    suspend fun getAllSubscriptionsOnce(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE channelId = :channelId LIMIT 1")
    suspend fun getSubscriptionByChannelId(channelId: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptions(subs: List<SubscriptionEntity>)

    @Query("DELETE FROM subscriptions WHERE channelId = :channelId")
    suspend fun deleteSubscription(channelId: String)

    @Query("UPDATE subscriptions SET isRemote = 0, remoteSubscriptionId = NULL, source = 'local' WHERE isLocal = 1 AND isRemote = 1")
    suspend fun detachRemoteFromLocalSubscriptions()

    @Query("DELETE FROM subscriptions WHERE isLocal = 0")
    suspend fun deleteRemoteOnlySubscriptions()

    @Transaction
    suspend fun clearRemoteSubscriptions() {
        detachRemoteFromLocalSubscriptions()
        deleteRemoteOnlySubscriptions()
    }

    @Query("DELETE FROM subscriptions")
    suspend fun clearSubscriptions()

    @Query("SELECT * FROM video_catalog")
    fun observeVideoCatalog(): Flow<List<VideoCatalogEntity>>

    @Query("SELECT * FROM video_catalog")
    suspend fun getVideoCatalogOnce(): List<VideoCatalogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoCatalog(entry: VideoCatalogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoCatalogList(entries: List<VideoCatalogEntity>)

    @Query(
        """
        DELETE FROM video_catalog
        WHERE videoId NOT IN (
            SELECT videoId FROM history
            UNION SELECT videoId FROM likes
            UNION SELECT videoId FROM saves
            UNION SELECT videoId FROM playlist_items
        )
        AND videoId NOT IN (
            SELECT videoId FROM video_catalog ORDER BY updatedAt DESC LIMIT :keepLimit
        )
        """
    )
    suspend fun pruneVideoCatalog(keepLimit: Int = 500)

    @Query("DELETE FROM video_catalog")
    suspend fun clearVideoCatalog()

    @Transaction
    suspend fun mergeChannelSubscriptionId(oldChannelId: String, replacement: SubscriptionEntity) {
        if (oldChannelId != replacement.channelId) {
            deleteSubscription(oldChannelId)
        }
        upsertSubscription(replacement)
    }

    @Transaction
    suspend fun replaceRemoteSubscriptions(subs: List<SubscriptionEntity>) {
        val existingById = getAllSubscriptionsOnce().associateBy { it.channelId }
        val incomingIds = subs.mapTo(HashSet(subs.size)) { it.channelId }

        for ((channelId, existing) in existingById) {
            if (channelId !in incomingIds) {
                if (existing.isLocal) {
                    if (existing.isRemote || existing.remoteSubscriptionId != null || existing.source != PlaylistEntity.SOURCE_LOCAL) {
                        upsertSubscription(
                            existing.copy(
                                source = PlaylistEntity.SOURCE_LOCAL,
                                remoteSubscriptionId = null,
                                isRemote = false
                            )
                        )
                    }
                } else {
                    deleteSubscription(channelId)
                }
            }
        }

        if (subs.isNotEmpty()) {
            val merged = subs.map { remote ->
                val prev = existingById[remote.channelId]
                remote.copy(
                    subscribedAt = prev?.subscribedAt ?: remote.subscribedAt,
                    source = PlaylistEntity.SOURCE_YOUTUBE,
                    isLocal = prev?.isLocal ?: false,
                    isRemote = true
                )
            }
            upsertSubscriptions(merged)
        }
    }

    @Transaction
    suspend fun promoteLocalPlaylist(
        localPlaylistId: String,
        remoteId: String,
        remoteItemIds: Map<String, String>,
        syncedAt: Long
    ): String? {
        val existing = getPlaylistById(localPlaylistId) ?: return null
        val existingItems = getPlaylistItemsForPlaylist(localPlaylistId)
        val newId = "yt-$remoteId"
        insertPlaylist(
            PlaylistEntity(
                id = newId,
                name = existing.name,
                isPrivate = existing.isPrivate,
                createdAt = existing.createdAt,
                source = PlaylistEntity.SOURCE_YOUTUBE,
                remoteId = remoteId,
                syncedAt = syncedAt
            )
        )
        if (existingItems.isNotEmpty()) {
            upsertPlaylistItems(
                existingItems.map { item ->
                    PlaylistItemEntity(
                        playlistId = newId,
                        videoId = item.videoId,
                        position = item.position,
                        remoteItemId = remoteItemIds[item.videoId] ?: item.remoteItemId
                    )
                }
            )
        }
        if (localPlaylistId != newId) {
            deletePlaylist(localPlaylistId)
        }
        return newId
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
        pruneVideoCatalog()
    }

    @Query("SELECT * FROM pending_sync_mutations ORDER BY createdAt ASC")
    suspend fun getAllPendingMutationsOnce(): List<PendingSyncMutationEntity>

    @Query("SELECT * FROM pending_sync_mutations WHERE `key` = :key LIMIT 1")
    suspend fun getPendingMutationByKey(key: String): PendingSyncMutationEntity?

    @Query("SELECT COUNT(*) FROM pending_sync_mutations")
    fun observePendingMutationCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_sync_mutations WHERE type = :type")
    fun observePendingMutationCountByType(type: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_sync_mutations WHERE type != :type")
    fun observePendingMutationCountExcludingType(type: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingMutation(mutation: PendingSyncMutationEntity)

    @Query("DELETE FROM pending_sync_mutations WHERE `key` = :key")
    suspend fun deletePendingMutation(key: String)

    @Query("DELETE FROM pending_sync_mutations WHERE type = :type")
    suspend fun deletePendingMutationsByType(type: String)

    @Query("DELETE FROM pending_sync_mutations")
    suspend fun clearPendingMutations()

    @Transaction
    suspend fun mergeLikedVideosFromYouTube(
        items: List<LikedVideoEntity>,
        removedRemoteIds: Set<String> = emptySet()
    ): List<LikedVideoEntity> {
        val newlyAdded = mutableListOf<LikedVideoEntity>()
        if (items.isNotEmpty()) {
            val existingLikes = getLikesOnce().associateBy { it.videoId }
            val existingDislikes = getDislikesOnce().mapTo(HashSet()) { it.videoId }
            for (item in items) {
                if (item.videoId.isBlank()) continue
                // Never clobber an explicit local dislike with a synthetic sync timestamp.
                if (item.videoId in existingDislikes) continue
                val existing = existingLikes[item.videoId]
                if (existing == null) {
                    upsertLike(item)
                    newlyAdded.add(item)
                } else if (existing.title.isBlank() && item.title.isNotBlank()) {
                    upsertLike(item.copy(likedAt = existing.likedAt))
                }
            }
        }
        for (removedId in removedRemoteIds) {
            if (removedId.isNotBlank()) {
                deleteLike(removedId)
            }
        }
        return newlyAdded
    }

    @Transaction
    suspend fun clearRemoteAccountCache(
        clearSyncedLikes: Boolean = false,
        clearWatchHistory: Boolean = false,
        clearDislikedVideos: Boolean = false
    ) {
        clearRemoteSubscriptions()
        clearRemotePlaylists()
        clearPartialLocalPlaylistItemRemoteIds()
        clearPartialLocalPlaylistRemoteIds()
        clearPendingMutations()
        if (clearSyncedLikes) {
            clearLikes()
        }
        if (clearWatchHistory) {
            clearHistory()
        }
        if (clearDislikedVideos) {
            clearDislikes()
        }
        pruneVideoCatalog()
    }

    @Transaction
    suspend fun clearLocalPersonalLibraryForAccountSwitch() {
        clearHistory()
        clearLikes()
        clearDislikes()
        clearSaves()
        deletePendingMutationsByType(PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS)
        pruneVideoCatalog()
    }

    @Query("SELECT * FROM offline_video_extras WHERE videoId = :videoId LIMIT 1")
    suspend fun getOfflineVideoExtras(videoId: String): OfflineVideoExtrasEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOfflineVideoExtras(entry: OfflineVideoExtrasEntity)

    @Query("DELETE FROM offline_video_extras WHERE videoId = :videoId")
    suspend fun deleteOfflineVideoExtras(videoId: String)

    @Query("DELETE FROM offline_video_extras")
    suspend fun clearOfflineVideoExtras()

    @Transaction
    suspend fun mergeBackupPayload(payload: HampVidBackupPayload): BackupImportSummary {
        var playlistsMerged = 0
        var subsMerged = 0
        var likesMerged = 0
        var dislikesMerged = 0
        var savesMerged = 0
        val catalogEntries = mutableListOf<VideoCatalogEntity>()

        val existingPlaylists = getPlaylistsOnce().associateBy { it.id }
        for (pl in payload.playlists) {
            if (pl.id !in existingPlaylists) {
                insertPlaylist(
                    PlaylistEntity(
                        id = pl.id,
                        name = pl.name,
                        isPrivate = pl.isPrivate,
                        createdAt = pl.createdAt,
                        source = PlaylistEntity.SOURCE_LOCAL
                    )
                )
            }
            val existingIds = getPlaylistItemsForPlaylist(pl.id).mapTo(HashSet()) { it.videoId }
            val newItems = pl.videoIds
                .filter { it !in existingIds }
                .mapIndexed { idx, vid ->
                    PlaylistItemEntity(
                        playlistId = pl.id,
                        videoId = vid,
                        position = (existingIds.size + idx).toLong(),
                        remoteItemId = null
                    )
                }
            if (newItems.isNotEmpty()) upsertPlaylistItems(newItems)
            if (pl.id !in existingPlaylists || newItems.isNotEmpty()) playlistsMerged++
        }

        val existingSubs = getAllSubscriptionsOnce().associateBy { it.channelId }
        for (sub in payload.subscriptions) {
            if (sub.channelId !in existingSubs) {
                upsertSubscription(
                    SubscriptionEntity(
                        channelId = sub.channelId,
                        name = sub.name,
                        thumbnail = LocalBackupCodec.sanitizeHttpsUrl(sub.thumbnail),
                        subscribedAt = sub.subscribedAt,
                        source = PlaylistEntity.SOURCE_LOCAL,
                        isLocal = true,
                        isRemote = false
                    )
                )
                subsMerged++
            }
        }

        val existingLikes = getLikesOnce().associateBy { it.videoId }
        val existingDislikes = getDislikesOnce().associateBy { it.videoId }
        val backupLikesById = payload.likes.associateBy { it.videoId }
        val backupDislikesById = payload.dislikes.associateBy { it.videoId }

        for (like in payload.likes) {
            val safeThumb = LocalBackupCodec.sanitizeHttpsUrl(like.thumbnail)
            if (like.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(like.videoId, like.title, like.channel, safeThumb, like.timestampMs))
            }
            val conflictingBackupDislike = backupDislikesById[like.videoId]
            if (conflictingBackupDislike != null && conflictingBackupDislike.timestampMs > like.timestampMs) {
                continue
            }
            if (like.videoId !in existingLikes) {
                val prevDislike = existingDislikes[like.videoId]
                if (prevDislike != null && prevDislike.dislikedAt > like.timestampMs) {
                    continue
                }
                if (prevDislike != null) {
                    deleteDislike(like.videoId)
                }
                upsertLike(
                    LikedVideoEntity(
                        videoId = like.videoId,
                        title = like.title,
                        channel = like.channel,
                        thumbnail = safeThumb,
                        likedAt = like.timestampMs
                    )
                )
                likesMerged++
            }
        }

        for (dislike in payload.dislikes) {
            val conflictingBackupLike = backupLikesById[dislike.videoId]
            if (conflictingBackupLike != null && conflictingBackupLike.timestampMs >= dislike.timestampMs) {
                continue
            }
            if (dislike.videoId !in existingDislikes) {
                val prevLike = existingLikes[dislike.videoId]
                if (prevLike != null && prevLike.likedAt >= dislike.timestampMs) {
                    continue
                }
                if (prevLike != null) {
                    deleteLike(dislike.videoId)
                }
                upsertDislike(
                    DislikedVideoEntity(
                        videoId = dislike.videoId,
                        dislikedAt = dislike.timestampMs
                    )
                )
                dislikesMerged++
            }
        }

        val existingSaves = getSavesOnce().associateBy { it.videoId }
        for (save in payload.saves) {
            val safeThumb = LocalBackupCodec.sanitizeHttpsUrl(save.thumbnail)
            if (save.videoId !in existingSaves) {
                upsertSave(
                    SavedVideoEntity(
                        videoId = save.videoId,
                        title = save.title,
                        channel = save.channel,
                        thumbnail = safeThumb,
                        savedAt = save.timestampMs
                    )
                )
                savesMerged++
            }
            if (save.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(save.videoId, save.title, save.channel, safeThumb, save.timestampMs))
            }
        }

        val existingHistory = getHistoryOnce().associateBy { it.videoId }
        val touchedHistory = mutableSetOf<String>()
        for (h in payload.history) {
            val safeThumb = LocalBackupCodec.sanitizeHttpsUrl(h.thumbnail)
            val prev = existingHistory[h.videoId]
            if (prev == null || h.timestampMs > prev.lastWatchedAt) {
                upsertHistory(
                    HistoryEntity(
                        videoId = h.videoId,
                        title = h.title,
                        channel = h.channel,
                        thumbnail = safeThumb,
                        progress = h.progress.coerceIn(0f, 1f),
                        lastWatchedAt = h.timestampMs
                    )
                )
                touchedHistory.add(h.videoId)
            }
            if (h.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(h.videoId, h.title, h.channel, safeThumb, h.timestampMs))
            }
        }

        if (catalogEntries.isNotEmpty()) {
            upsertVideoCatalogList(catalogEntries)
        }
        pruneHistory()
        val survivingHistoryIds = if (touchedHistory.isEmpty()) emptySet() else getHistoryOnce().mapTo(HashSet()) { it.videoId }
        val historyMerged = touchedHistory.count { it in survivingHistoryIds }
        return BackupImportSummary(playlistsMerged, subsMerged, likesMerged, savesMerged, historyMerged, dislikesMerged)
    }

    @Transaction
    suspend fun resetAllLocalData() {
        clearHistory()
        clearLikes()
        clearDislikes()
        clearSaves()
        clearPlaylists()
        clearSubscriptions()
        clearVideoCatalog()
        clearOfflineVideoExtras()
        clearPendingMutations()
    }
}
