package com.hamp.vid.data.db

import com.hamp.vid.data.cloud.CloudLibraryItem
import com.hamp.vid.data.cloud.CloudPlaylistRecord
import com.hamp.vid.data.cloud.CloudSubscriptionRecord
import com.hamp.vid.data.cloud.FirestoreLibraryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

data class LocalVideoMetadata(
    val title: String,
    val channel: String,
    val thumbnail: String
)

class LibraryRepository(
    private val dao: HampVidDao,
    private val cloudSync: FirestoreLibraryRepository? = null,
    private val isCloudSyncActive: () -> Boolean = { false }
) {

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

    suspend fun getSnapshotForCloudUpload(): CloudUploadSnapshot {
        val hist = dao.getHistoryOnce()
        val likeEntities = dao.getLikesOnce()
        val saveEntities = dao.getSavesOnce()
        val catalogEntities = dao.getVideoCatalogOnce()
        val likes = likeEntities.mapTo(HashSet()) { it.videoId }
        val saves = saveEntities.mapTo(HashSet()) { it.videoId }
        val pls = dao.getPlaylistsOnce()
        val subs = dao.getAllSubscriptionsOnce()
        val catalog = buildMap {
            saveEntities.forEach {
                if (it.title.isNotBlank()) put(it.videoId, LocalVideoMetadata(it.title, it.channel, it.thumbnail))
            }
            likeEntities.forEach {
                if (it.title.isNotBlank()) put(it.videoId, LocalVideoMetadata(it.title, it.channel, it.thumbnail))
            }
            hist.forEach {
                if (it.title.isNotBlank()) put(it.videoId, LocalVideoMetadata(it.title, it.channel, it.thumbnail))
            }
            catalogEntities.forEach {
                if (it.title.isNotBlank()) put(it.videoId, LocalVideoMetadata(it.title, it.channel, it.thumbnail))
            }
        }
        val playlistModels = pls.map { pl ->
            val items = dao.getPlaylistItemsForPlaylist(pl.id)
            PlaylistModel(
                id = pl.id,
                name = pl.name,
                isPrivate = pl.isPrivate,
                createdAt = pl.createdAt,
                videoIds = items.map { it.videoId },
                source = pl.source,
                remoteId = pl.remoteId,
                syncedAt = pl.syncedAt
            )
        }
        return CloudUploadSnapshot(hist, likes, saves, playlistModels, subs, catalog)
    }

    suspend fun mergeLibraryItemsFromCloud(items: List<CloudLibraryItem>) {
        if (items.isEmpty()) return
        val existingHistory = dao.getHistoryOnce().associateBy { it.videoId }
        val existingLikes = dao.getLikesOnce().associateBy { it.videoId }
        val existingSaves = dao.getSavesOnce().associateBy { it.videoId }
        val catalogEntries = mutableListOf<VideoCatalogEntity>()

        for (item in items) {
            val vid = item.videoId.ifBlank { item.id }
            if (vid.isBlank()) continue
            val updatedMs = (item.updatedAt?.toDate()?.time ?: item.lastWatchedAtMs).coerceAtLeast(1L)
            if (item.title.isNotBlank()) {
                catalogEntries.add(
                    VideoCatalogEntity(
                        videoId = vid,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        updatedAt = updatedMs
                    )
                )
            }
            if (item.lastWatchedAtMs > 0L) {
                val localHist = existingHistory[vid]
                if (localHist == null || item.lastWatchedAtMs > localHist.lastWatchedAt) {
                    dao.upsertHistory(
                        HistoryEntity(
                            videoId = vid,
                            title = item.title,
                            channel = item.channel,
                            thumbnail = item.thumbnail,
                            progress = item.watchProgress.toFloat().coerceIn(0f, 1f),
                            lastWatchedAt = item.lastWatchedAtMs
                        )
                    )
                }
            }
            if (item.liked && vid !in existingLikes) {
                dao.upsertLike(
                    LikedVideoEntity(
                        videoId = vid,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        likedAt = (item.likedAtMs ?: updatedMs).coerceAtLeast(1L)
                    )
                )
            }
            if (item.saved && vid !in existingSaves) {
                dao.upsertSave(
                    SavedVideoEntity(
                        videoId = vid,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        savedAt = (item.savedAtMs ?: updatedMs).coerceAtLeast(1L)
                    )
                )
            }
        }
        if (catalogEntries.isNotEmpty()) {
            dao.upsertVideoCatalogList(catalogEntries)
        }
        dao.pruneHistory()
    }

    suspend fun mergePlaylistsFromCloud(cloudPlaylists: List<CloudPlaylistRecord>) {
        if (cloudPlaylists.isEmpty()) return
        val existingById = dao.getPlaylistsOnce().associateBy { it.id }
        for (cloudPl in cloudPlaylists) {
            val plId = cloudPl.id.trim()
            if (plId.isBlank() || cloudPl.name.isBlank()) continue
            val existing = existingById[plId]
            if (existing == null) {
                dao.insertPlaylist(
                    PlaylistEntity(
                        id = plId,
                        name = cloudPl.name,
                        isPrivate = cloudPl.privateOnly,
                        createdAt = cloudPl.createdAtMs.coerceAtLeast(1L),
                        source = cloudPl.source,
                        remoteId = cloudPl.remoteId,
                        syncedAt = cloudPl.syncedAtMs
                    )
                )
            } else {
                val mergedSource = if (existing.source == PlaylistEntity.SOURCE_YOUTUBE || cloudPl.source == PlaylistEntity.SOURCE_YOUTUBE) {
                    PlaylistEntity.SOURCE_YOUTUBE
                } else {
                    existing.source
                }
                val mergedRemoteId = cloudPl.remoteId?.takeIf { it.isNotBlank() } ?: existing.remoteId
                val mergedSyncedAt = maxOf(cloudPl.syncedAtMs ?: 0L, existing.syncedAt ?: 0L).takeIf { it > 0L }
                if (existing.name != cloudPl.name ||
                    existing.isPrivate != cloudPl.privateOnly ||
                    existing.source != mergedSource ||
                    existing.remoteId != mergedRemoteId ||
                    existing.syncedAt != mergedSyncedAt
                ) {
                    dao.updatePlaylistMetadata(
                        playlistId = plId,
                        name = cloudPl.name,
                        isPrivate = cloudPl.privateOnly,
                        source = mergedSource,
                        remoteId = mergedRemoteId,
                        syncedAt = mergedSyncedAt
                    )
                }
            }
            val existingItemIds = dao.getPlaylistItemsForPlaylist(plId).mapTo(HashSet()) { it.videoId }
            val newItems = cloudPl.videoIds
                .filter { it.isNotBlank() && it !in existingItemIds }
                .mapIndexed { idx, vid ->
                    PlaylistItemEntity(
                        playlistId = plId,
                        videoId = vid,
                        position = (existingItemIds.size + idx).toLong(),
                        remoteItemId = null
                    )
                }
            if (newItems.isNotEmpty()) {
                dao.upsertPlaylistItems(newItems)
            }
        }
    }

    suspend fun mergeSubscriptionsFromCloud(cloudSubs: List<CloudSubscriptionRecord>) {
        if (cloudSubs.isEmpty()) return
        val existingById = dao.getAllSubscriptionsOnce().associateBy { it.channelId }
        val toUpsert = mutableListOf<SubscriptionEntity>()
        for (cloudSub in cloudSubs) {
            if (cloudSub.channelId.isBlank()) continue
            val existing = existingById[cloudSub.channelId]
            if (existing == null) {
                toUpsert.add(
                    SubscriptionEntity(
                        channelId = cloudSub.channelId,
                        name = cloudSub.name.ifBlank { cloudSub.channelId },
                        thumbnail = cloudSub.thumbnail,
                        subscribedAt = cloudSub.subscribedAtMs.coerceAtLeast(1L),
                        source = cloudSub.source,
                        remoteSubscriptionId = cloudSub.remoteSubscriptionId,
                        isLocal = cloudSub.localFlag,
                        isRemote = cloudSub.remoteFlag
                    )
                )
            } else {
                val mergedLocal = existing.isLocal || cloudSub.localFlag
                val mergedRemote = existing.isRemote || cloudSub.remoteFlag
                val mergedSource = if (mergedRemote) PlaylistEntity.SOURCE_YOUTUBE else existing.source
                val mergedRemoteSubId = cloudSub.remoteSubscriptionId?.takeIf { it.isNotBlank() }
                    ?: existing.remoteSubscriptionId
                val mergedName = cloudSub.name.takeIf { it.isNotBlank() && it != cloudSub.channelId }
                    ?: existing.name.ifBlank { cloudSub.channelId }
                val mergedThumb = cloudSub.thumbnail.takeIf { it.isNotBlank() } ?: existing.thumbnail
                val mergedSubscribedAt = maxOf(existing.subscribedAt, cloudSub.subscribedAtMs.coerceAtLeast(1L))
                val updated = existing.copy(
                    name = mergedName,
                    thumbnail = mergedThumb,
                    subscribedAt = mergedSubscribedAt,
                    source = mergedSource,
                    remoteSubscriptionId = mergedRemoteSubId,
                    isLocal = mergedLocal,
                    isRemote = mergedRemote
                )
                if (updated != existing) {
                    toUpsert.add(updated)
                }
            }
        }
        if (toUpsert.isNotEmpty()) {
            dao.upsertSubscriptions(toUpsert)
        }
    }

    suspend fun getHistoryEntry(videoId: String): HistoryEntity? =
        dao.getHistoryByVideoId(videoId)

    suspend fun recordHistory(videoId: String, meta: LocalVideoMetadata, progress: Float? = null) {
        val now = System.currentTimeMillis()
        val existing = dao.getHistoryByVideoId(videoId)
        val safeProgress = when {
            progress != null -> if (progress.isFinite()) progress.coerceIn(0f, 1f) else (existing?.progress ?: 0f)
            else -> existing?.progress ?: 0f
        }
        dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
        dao.upsertHistory(HistoryEntity(videoId, meta.title, meta.channel, meta.thumbnail, safeProgress, now))
        dao.pruneHistory()
        dao.pruneVideoCatalog()
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.upsertLibraryItemProgress(videoId, meta.title, meta.channel, meta.thumbnail, safeProgress, now)
        }
    }

    suspend fun toggleLike(videoId: String, meta: LocalVideoMetadata?, currentlyLiked: Boolean) {
        val now = System.currentTimeMillis()
        if (currentlyLiked) {
            dao.deleteLike(videoId)
        } else {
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
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.setVideoLiked(
                videoId = videoId,
                title = meta?.title.orEmpty(),
                channel = meta?.channel.orEmpty(),
                thumbnail = meta?.thumbnail.orEmpty(),
                liked = !currentlyLiked,
                likedAtMs = now
            )
        }
    }

    suspend fun toggleSave(videoId: String, meta: LocalVideoMetadata?, currentlySaved: Boolean) {
        val now = System.currentTimeMillis()
        if (currentlySaved) {
            dao.deleteSave(videoId)
        } else {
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
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.setVideoSaved(
                videoId = videoId,
                title = meta?.title.orEmpty(),
                channel = meta?.channel.orEmpty(),
                thumbnail = meta?.thumbnail.orEmpty(),
                saved = !currentlySaved,
                savedAtMs = now
            )
        }
    }

    suspend fun createPlaylist(name: String): String? {
        val normalized = name.trim()
        if (normalized.isEmpty()) return null
        val now = System.currentTimeMillis()
        val id = "local-$now-${UUID.randomUUID().toString().take(6)}"
        dao.insertPlaylist(
            PlaylistEntity(
                id = id,
                name = normalized,
                isPrivate = true,
                createdAt = now,
                source = PlaylistEntity.SOURCE_LOCAL
            )
        )
        syncPlaylistToCloud(id)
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
        syncPlaylistToCloud(id)
        return id
    }

    suspend fun savePlaylistRemoteId(playlistId: String, remoteId: String) {
        dao.setPlaylistRemoteId(playlistId, remoteId, System.currentTimeMillis())
        syncPlaylistToCloud(playlistId)
    }

    suspend fun savePlaylistItemRemoteId(playlistId: String, videoId: String, remoteItemId: String) {
        dao.setPlaylistItemRemoteId(playlistId, videoId, remoteItemId)
    }

    suspend fun promoteLocalPlaylistToSynced(
        localPlaylistId: String,
        remoteId: String,
        remoteItemIds: Map<String, String>
    ): String {
        val newId = dao.promoteLocalPlaylist(
            localPlaylistId = localPlaylistId,
            remoteId = remoteId,
            remoteItemIds = remoteItemIds,
            syncedAt = System.currentTimeMillis()
        ) ?: throw IllegalStateException("Playlist was removed before upload finished.")
        if (cloudSync != null && isCloudSyncActive() && localPlaylistId != newId) {
            cloudSync.deletePlaylist(localPlaylistId)
        }
        syncPlaylistToCloud(newId)
        return newId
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
        syncPlaylistToCloud(playlistId)
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        dao.removeVideoFromPlaylist(playlistId, videoId)
        syncPlaylistToCloud(playlistId)
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.deletePlaylist(playlistId)
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.deletePlaylist(playlistId)
        }
    }

    suspend fun getSubscription(channelId: String): SubscriptionEntity? =
        dao.getSubscriptionByChannelId(channelId)

    suspend fun deleteSubscription(channelId: String) {
        dao.deleteSubscription(channelId)
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.deleteSubscription(channelId)
        }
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
            if (cloudSync != null && isCloudSyncActive()) {
                cloudSync.deleteSubscription(channelId)
            }
        } else {
            val entity = SubscriptionEntity(
                channelId = channelId,
                name = name,
                thumbnail = thumbnail,
                subscribedAt = System.currentTimeMillis(),
                source = source,
                remoteSubscriptionId = remoteSubscriptionId,
                isLocal = isLocal,
                isRemote = isRemote
            )
            dao.upsertSubscription(entity)
            if (cloudSync != null && isCloudSyncActive()) {
                cloudSync.upsertSubscription(entity)
            }
        }
    }

    suspend fun upsertSubscriptionDirect(sub: SubscriptionEntity) {
        dao.upsertSubscription(sub)
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.upsertSubscription(sub)
        }
    }

    suspend fun mergeChannelSubscriptionId(oldChannelId: String, replacement: SubscriptionEntity) {
        dao.mergeChannelSubscriptionId(oldChannelId, replacement)
        if (cloudSync != null && isCloudSyncActive()) {
            if (oldChannelId != replacement.channelId) {
                cloudSync.deleteSubscription(oldChannelId)
            }
            cloudSync.upsertSubscription(replacement)
        }
    }

    suspend fun replaceRemoteSubscriptions(subs: List<SubscriptionEntity>) {
        dao.replaceRemoteSubscriptions(subs)
        if (cloudSync != null && isCloudSyncActive()) {
            for (sub in subs.take(50)) {
                cloudSync.upsertSubscription(sub)
            }
        }
    }

    suspend fun replaceRemotePlaylists(
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        catalog: List<VideoCatalogEntity>
    ) {
        dao.replaceRemotePlaylists(playlists, items, catalog)
        if (cloudSync != null && isCloudSyncActive()) {
            val grouped = items.groupBy { it.playlistId }
            for (pl in playlists.take(30)) {
                cloudSync.upsertPlaylist(
                    PlaylistModel(
                        id = pl.id,
                        name = pl.name,
                        isPrivate = pl.isPrivate,
                        createdAt = pl.createdAt,
                        videoIds = grouped[pl.id]?.map { it.videoId }.orEmpty(),
                        source = pl.source,
                        remoteId = pl.remoteId,
                        syncedAt = pl.syncedAt
                    )
                )
            }
        }
    }

    suspend fun clearRemoteAccountCache() {
        dao.clearRemoteAccountCache()
    }

    suspend fun clearHistory() {
        dao.clearHistory()
        dao.pruneVideoCatalog(keepLimit = 0)
    }

    suspend fun getOfflineExtras(videoId: String): OfflineVideoExtrasEntity? =
        dao.getOfflineVideoExtras(videoId)

    suspend fun saveOfflineExtras(entity: OfflineVideoExtrasEntity) {
        dao.upsertOfflineVideoExtras(entity)
    }

    suspend fun deleteOfflineExtras(videoId: String) {
        dao.deleteOfflineVideoExtras(videoId)
    }

    suspend fun clearOfflineExtras() {
        dao.clearOfflineVideoExtras()
    }

    suspend fun buildBackupSnapshot(exportedAtMs: Long = System.currentTimeMillis()): HampVidBackupPayload {
        val pls = dao.getPlaylistsOnce().map { pl ->
            BackupPlaylistEntry(
                id = pl.id,
                name = pl.name,
                isPrivate = pl.isPrivate,
                createdAt = pl.createdAt,
                videoIds = dao.getPlaylistItemsForPlaylist(pl.id).map { it.videoId }
            )
        }
        val subs = dao.getAllSubscriptionsOnce().map { sub ->
            BackupSubscriptionEntry(
                channelId = sub.channelId,
                name = sub.name,
                thumbnail = sub.thumbnail,
                subscribedAt = sub.subscribedAt
            )
        }
        val likes = dao.getLikesOnce().map {
            BackupVideoEntry(it.videoId, it.title, it.channel, it.thumbnail, it.likedAt)
        }
        val saves = dao.getSavesOnce().map {
            BackupVideoEntry(it.videoId, it.title, it.channel, it.thumbnail, it.savedAt)
        }
        val hist = dao.getHistoryOnce().map {
            BackupVideoEntry(it.videoId, it.title, it.channel, it.thumbnail, it.lastWatchedAt, it.progress)
        }
        return HampVidBackupPayload(
            schemaVersion = HampVidBackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAtMs = exportedAtMs,
            playlists = pls,
            subscriptions = subs,
            likes = likes,
            saves = saves,
            history = hist
        )
    }

    suspend fun importBackupMerge(payload: HampVidBackupPayload): BackupImportSummary {
        var playlistsMerged = 0
        var subsMerged = 0
        var likesMerged = 0
        var savesMerged = 0
        var historyMerged = 0
        val catalogEntries = mutableListOf<VideoCatalogEntity>()

        val existingPlaylists = dao.getPlaylistsOnce().associateBy { it.id }
        for (pl in payload.playlists) {
            if (pl.id !in existingPlaylists) {
                dao.insertPlaylist(
                    PlaylistEntity(
                        id = pl.id,
                        name = pl.name,
                        isPrivate = pl.isPrivate,
                        createdAt = pl.createdAt,
                        source = PlaylistEntity.SOURCE_LOCAL
                    )
                )
            }
            val existingIds = dao.getPlaylistItemsForPlaylist(pl.id).mapTo(HashSet()) { it.videoId }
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
            if (newItems.isNotEmpty()) dao.upsertPlaylistItems(newItems)
            if (pl.id !in existingPlaylists || newItems.isNotEmpty()) playlistsMerged++
        }

        val existingSubs = dao.getAllSubscriptionsOnce().associateBy { it.channelId }
        for (sub in payload.subscriptions) {
            if (sub.channelId !in existingSubs) {
                dao.upsertSubscription(
                    SubscriptionEntity(
                        channelId = sub.channelId,
                        name = sub.name,
                        thumbnail = sub.thumbnail,
                        subscribedAt = sub.subscribedAt,
                        source = PlaylistEntity.SOURCE_LOCAL,
                        isLocal = true,
                        isRemote = false
                    )
                )
                subsMerged++
            }
        }

        val existingLikes = dao.getLikesOnce().associateBy { it.videoId }
        for (like in payload.likes) {
            if (like.videoId !in existingLikes) {
                dao.upsertLike(
                    LikedVideoEntity(
                        videoId = like.videoId,
                        title = like.title,
                        channel = like.channel,
                        thumbnail = like.thumbnail,
                        likedAt = like.timestampMs
                    )
                )
                likesMerged++
            }
            if (like.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(like.videoId, like.title, like.channel, like.thumbnail, like.timestampMs))
            }
        }

        val existingSaves = dao.getSavesOnce().associateBy { it.videoId }
        for (save in payload.saves) {
            if (save.videoId !in existingSaves) {
                dao.upsertSave(
                    SavedVideoEntity(
                        videoId = save.videoId,
                        title = save.title,
                        channel = save.channel,
                        thumbnail = save.thumbnail,
                        savedAt = save.timestampMs
                    )
                )
                savesMerged++
            }
            if (save.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(save.videoId, save.title, save.channel, save.thumbnail, save.timestampMs))
            }
        }

        val existingHistory = dao.getHistoryOnce().associateBy { it.videoId }
        for (h in payload.history) {
            val prev = existingHistory[h.videoId]
            if (prev == null || h.timestampMs > prev.lastWatchedAt) {
                dao.upsertHistory(
                    HistoryEntity(
                        videoId = h.videoId,
                        title = h.title,
                        channel = h.channel,
                        thumbnail = h.thumbnail,
                        progress = h.progress.coerceIn(0f, 1f),
                        lastWatchedAt = h.timestampMs
                    )
                )
                historyMerged++
            }
            if (h.title.isNotBlank()) {
                catalogEntries.add(VideoCatalogEntity(h.videoId, h.title, h.channel, h.thumbnail, h.timestampMs))
            }
        }

        if (catalogEntries.isNotEmpty()) {
            dao.upsertVideoCatalogList(catalogEntries)
        }
        dao.pruneHistory()
        return BackupImportSummary(playlistsMerged, subsMerged, likesMerged, savesMerged, historyMerged)
    }

    suspend fun resetAllLocalData() {
        dao.resetAllLocalData()
    }

    private suspend fun syncPlaylistToCloud(playlistId: String) {
        if (cloudSync == null || !isCloudSyncActive()) return
        val pl = dao.getPlaylistById(playlistId) ?: return
        val items = dao.getPlaylistItemsForPlaylist(playlistId)
        cloudSync.upsertPlaylist(
            PlaylistModel(
                id = pl.id,
                name = pl.name,
                isPrivate = pl.isPrivate,
                createdAt = pl.createdAt,
                videoIds = items.map { it.videoId },
                source = pl.source,
                remoteId = pl.remoteId,
                syncedAt = pl.syncedAt
            )
        )
    }
}

data class CloudUploadSnapshot(
    val history: List<HistoryEntity>,
    val likedIds: Set<String>,
    val savedIds: Set<String>,
    val playlists: List<PlaylistModel>,
    val subscriptions: List<SubscriptionEntity>,
    val catalog: Map<String, LocalVideoMetadata>
)
