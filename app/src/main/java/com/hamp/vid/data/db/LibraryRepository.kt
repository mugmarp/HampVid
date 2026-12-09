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
                videoIds = grouped[pl.id]?.map { it.videoId } ?: emptyList()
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
        dao.insertPlaylist(PlaylistEntity(id, normalized, isPrivate = true, createdAt = System.currentTimeMillis()))
        return id
    }

    suspend fun addVideoToPlaylist(playlistId: String, videoId: String, meta: LocalVideoMetadata?) {
        val now = System.currentTimeMillis()
        if (meta != null) {
            dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
        }
        dao.addVideoToPlaylist(PlaylistItemEntity(playlistId, videoId, now))
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        dao.removeVideoFromPlaylist(playlistId, videoId)
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun toggleSubscription(channelId: String, name: String, thumbnail: String, currentlySubscribed: Boolean) {
        if (currentlySubscribed) {
            dao.deleteSubscription(channelId)
        } else {
            dao.upsertSubscription(
                SubscriptionEntity(
                    channelId = channelId,
                    name = name,
                    thumbnail = thumbnail,
                    subscribedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun clearHistory() {
        dao.clearHistory()
    }

    suspend fun resetAllLocalData() {
        dao.resetAllLocalData()
    }
}
