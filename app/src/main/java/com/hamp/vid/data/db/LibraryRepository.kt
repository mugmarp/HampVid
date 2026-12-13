package com.hamp.vid.data.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

data class LocalVideoMetadata(
    val title: String,
    val channel: String,
    val thumbnail: String
)

class LibraryRepository(private val dao: HampVidDao) {

    val history: Flow<List<HistoryEntity>> = dao.observeHistory()

    val likedVideoIds: Flow<List<String>> = dao.observeLikes().map { list -> list.map { it.videoId } }

    val savedVideoIds: Flow<List<String>> = dao.observeSaves().map { list -> list.map { it.videoId } }

    val subscriptions: Flow<List<SubscriptionEntity>> = dao.observeSubscriptions()

    val playlists: Flow<List<PlaylistModel>> = combine(
        dao.observePlaylists(),
        dao.observeAllPlaylistItems()
    ) { pls, items ->
        val grouped = items.groupBy { it.playlistId }
        pls.map { pl ->
            PlaylistModel(
                id = pl.id,
                name = pl.name,
                isPrivate = pl.isPrivate,
                createdAt = pl.createdAt,
                videoIds = grouped[pl.id]?.map { it.videoId } ?: emptyList(),
                source = pl.source,
                remoteId = pl.remoteId,
                syncedAt = pl.syncedAt
            )
        }
    }

    val videoCatalog: Flow<Map<String, LocalVideoMetadata>> = combine(
        dao.observeVideoCatalog(),
        dao.observeHistory(),
        dao.observeLikes(),
        dao.observeSaves()
    ) { catalog, hist, likes, saves ->
        val map = mutableMapOf<String, LocalVideoMetadata>()
        saves.forEach {
            if (it.title.isNotBlank()) map[it.videoId] = LocalVideoMetadata(it.title, it.channel, it.thumbnail)
        }
        likes.forEach {
            if (it.title.isNotBlank()) map[it.videoId] = LocalVideoMetadata(it.title, it.channel, it.thumbnail)
        }
        hist.forEach {
            if (it.title.isNotBlank()) map[it.videoId] = LocalVideoMetadata(it.title, it.channel, it.thumbnail)
        }
        catalog.forEach {
            if (it.title.isNotBlank()) map[it.videoId] = LocalVideoMetadata(it.title, it.channel, it.thumbnail)
        }
        map
    }

    suspend fun recordHistory(videoId: String, meta: LocalVideoMetadata, progress: Float = 0f) {
        val now = System.currentTimeMillis()
        val safeProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
        dao.upsertHistory(HistoryEntity(videoId, meta.title, meta.channel, meta.thumbnail, safeProgress, now))
        dao.pruneHistory()
        dao.pruneVideoCatalog()
    }

    suspend fun toggleLike(videoId: String, meta: LocalVideoMetadata?, currentlyLiked: Boolean) {
        if (currentlyLiked) {
            dao.deleteLike(videoId)
        } else {
            val now = System.currentTimeMillis()
            if (meta != null) {
                dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
            }
            dao.upsertLike(
                LikedVideoEntity(
                    videoId = videoId,
                    title = meta?.title.orEmpty(),
                    channel = meta?.channel.orEmpty(),
                    thumbnail = meta?.thumbnail.orEmpty(),
                    likedAt = now
                )
            )
        }
    }

    suspend fun toggleSave(videoId: String, meta: LocalVideoMetadata?, currentlySaved: Boolean) {
        if (currentlySaved) {
            dao.deleteSave(videoId)
        } else {
            val now = System.currentTimeMillis()
            if (meta != null) {
                dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
            }
            dao.upsertSave(
                SavedVideoEntity(
                    videoId = videoId,
                    title = meta?.title.orEmpty(),
                    channel = meta?.channel.orEmpty(),
                    thumbnail = meta?.thumbnail.orEmpty(),
                    savedAt = now
                )
            )
        }
    }

    suspend fun createPlaylist(name: String): String? {
        val normalized = name.trim()
        if (normalized.isEmpty()) return null
        val id = "local-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
        dao.insertPlaylist(
            PlaylistEntity(
                id = id,
                name = normalized,
                isPrivate = true,
                createdAt = System.currentTimeMillis(),
                source = PlaylistEntity.SOURCE_LOCAL
            )
        )
        return id
    }

    suspend fun upsertSyncedPlaylist(
        remoteId: String,
        name: String,
        isPrivate: Boolean
    ): String {
        val now = System.currentTimeMillis()
        val id = "yt-$remoteId"
        dao.insertPlaylist(
            PlaylistEntity(
                id = id,
                name = name.trim(),
                isPrivate = isPrivate,
                createdAt = now,
                source = PlaylistEntity.SOURCE_YOUTUBE,
                remoteId = remoteId,
                syncedAt = now
            )
        )
        return id
    }

    suspend fun savePlaylistRemoteId(playlistId: String, remoteId: String) {
        dao.setPlaylistRemoteId(playlistId, remoteId, System.currentTimeMillis())
    }

    suspend fun savePlaylistItemRemoteId(playlistId: String, videoId: String, remoteItemId: String) {
        dao.setPlaylistItemRemoteId(playlistId, videoId, remoteItemId)
    }

    suspend fun promoteLocalPlaylistToSynced(
        localPlaylistId: String,
        remoteId: String,
        remoteItemIds: Map<String, String>
    ): String {
        return dao.promoteLocalPlaylist(
            localPlaylistId = localPlaylistId,
            remoteId = remoteId,
            remoteItemIds = remoteItemIds,
            syncedAt = System.currentTimeMillis()
        ) ?: throw IllegalStateException("Playlist was removed before upload finished.")
    }

    suspend fun getPlaylist(playlistId: String): PlaylistEntity? = dao.getPlaylistById(playlistId)

    suspend fun getPlaylistItems(playlistId: String): List<PlaylistItemEntity> =
        dao.getPlaylistItemsForPlaylist(playlistId)

    suspend fun getPlaylistItem(playlistId: String, videoId: String): PlaylistItemEntity? =
        dao.getPlaylistItem(playlistId, videoId)

    suspend fun addVideoToPlaylist(
        playlistId: String,
        videoId: String,
        meta: LocalVideoMetadata?,
        remoteItemId: String? = null
    ) {
        val now = System.currentTimeMillis()
        if (meta != null) {
            dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
        }
        val existing = dao.getPlaylistItem(playlistId, videoId)
        dao.addVideoToPlaylist(
            PlaylistItemEntity(
                playlistId = playlistId,
                videoId = videoId,
                position = existing?.position ?: now,
                remoteItemId = remoteItemId ?: existing?.remoteItemId
            )
        )
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        dao.removeVideoFromPlaylist(playlistId, videoId)
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun getSubscription(channelId: String): SubscriptionEntity? =
        dao.getSubscriptionByChannelId(channelId)

    suspend fun deleteSubscription(channelId: String) {
        dao.deleteSubscription(channelId)
    }

    suspend fun toggleSubscription(
        channelId: String,
        name: String,
        thumbnail: String,
        currentlySubscribed: Boolean,
        source: String = PlaylistEntity.SOURCE_LOCAL,
        remoteSubscriptionId: String? = null,
        isLocal: Boolean = (source == PlaylistEntity.SOURCE_LOCAL),
        isRemote: Boolean = (source == PlaylistEntity.SOURCE_YOUTUBE)
    ) {
        if (currentlySubscribed) {
            dao.deleteSubscription(channelId)
        } else {
            dao.upsertSubscription(
                SubscriptionEntity(
                    channelId = channelId,
                    name = name,
                    thumbnail = thumbnail,
                    subscribedAt = System.currentTimeMillis(),
                    source = source,
                    remoteSubscriptionId = remoteSubscriptionId,
                    isLocal = isLocal,
                    isRemote = isRemote
                )
            )
        }
    }

    suspend fun upsertSubscriptionDirect(sub: SubscriptionEntity) {
        dao.upsertSubscription(sub)
    }

    suspend fun mergeChannelSubscriptionId(oldChannelId: String, replacement: SubscriptionEntity) {
        dao.mergeChannelSubscriptionId(oldChannelId, replacement)
    }

    suspend fun replaceRemoteSubscriptions(subs: List<SubscriptionEntity>) {
        dao.replaceRemoteSubscriptions(subs)
    }

    suspend fun replaceRemotePlaylists(
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        catalog: List<VideoCatalogEntity>
    ) {
        dao.replaceRemotePlaylists(playlists, items, catalog)
    }

    suspend fun clearRemoteAccountCache() {
        dao.clearRemoteAccountCache()
    }

    suspend fun clearHistory() {
        dao.clearHistory()
        dao.pruneVideoCatalog(keepLimit = 0)
    }

    suspend fun resetAllLocalData() {
        dao.resetAllLocalData()
    }
}
