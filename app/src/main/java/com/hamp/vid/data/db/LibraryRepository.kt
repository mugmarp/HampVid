package com.hamp.vid.data.db

import com.hamp.vid.data.cloud.CloudHistoryQueueLogic
import com.hamp.vid.data.cloud.CloudLibraryItem
import com.hamp.vid.data.cloud.CloudPlaylistRecord
import com.hamp.vid.data.cloud.CloudSubscriptionRecord
import com.hamp.vid.data.cloud.FirestoreLibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class LocalVideoMetadata(
    val title: String,
    val channel: String,
    val thumbnail: String
)

class LibraryRepository(
    private val dao: HampVidDao,
    private val cloudSync: FirestoreLibraryRepository? = null,
    private val isCloudSyncActive: () -> Boolean = { false },
    private val activeCloudUid: () -> String? = { null },
    private val isOffline: () -> Boolean = { false },
    private val backgroundScope: CoroutineScope? = null,
    private val cloudHistoryWriter: (suspend (
        videoId: String,
        title: String,
        channel: String,
        thumbnail: String,
        progress: Float,
        lastWatchedAtMs: Long
    ) -> Result<Unit>)? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val canQueueOfflineCloudHistory: () -> Boolean = isCloudSyncActive
) {
    private val cloudHistoryFlushMutex = Mutex()
    private val cloudHistoryNextRetryAtMs = ConcurrentHashMap<String, Long>()
    private val _cloudHistorySyncError = MutableStateFlow<String?>(null)
    val cloudHistorySyncError: StateFlow<String?> = _cloudHistorySyncError.asStateFlow()

    private fun hasCloudHistoryWriter(): Boolean = cloudHistoryWriter != null || cloudSync != null

    private suspend fun writeCloudHistoryProgress(
        videoId: String,
        title: String,
        channel: String,
        thumbnail: String,
        progress: Float,
        lastWatchedAtMs: Long
    ): Result<Unit> {
        val override = cloudHistoryWriter
        return if (override != null) {
            override(videoId, title, channel, thumbnail, progress, lastWatchedAtMs)
        } else {
            checkNotNull(cloudSync).upsertLibraryItemProgress(
                videoId = videoId,
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                progress = progress,
                lastWatchedAtMs = lastWatchedAtMs
            )
        }
    }

    val history: Flow<List<HistoryEntity>> = dao.observeHistory()

    val likedVideoIds: Flow<List<String>> = dao.observeLikes().map { list -> list.map { it.videoId } }

    val dislikedVideoIds: Flow<Set<String>> = dao.observeDislikes().map { list -> list.mapTo(HashSet()) { it.videoId } }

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
        val dislikeEntities = dao.getDislikesOnce()
        val saveEntities = dao.getSavesOnce()
        val catalogEntities = dao.getVideoCatalogOnce()
        val likes = likeEntities.mapTo(HashSet()) { it.videoId }
        val dislikes = dislikeEntities.mapTo(HashSet()) { it.videoId }
        val likedAtById = likeEntities.associate { it.videoId to it.likedAt }
        val dislikedAtById = dislikeEntities.associate { it.videoId to it.dislikedAt }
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
        return CloudUploadSnapshot(hist, likes, saves, playlistModels, subs, catalog, dislikes, likedAtById, dislikedAtById)
    }

    suspend fun mergeLibraryItemsFromCloud(items: List<CloudLibraryItem>) {
        if (items.isEmpty()) return
        val existingHistory = dao.getHistoryOnce().associateBy { it.videoId }
        val existingLikes = dao.getLikesOnce().associateBy { it.videoId }
        val existingDislikes = dao.getDislikesOnce().associateBy { it.videoId }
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
            val cloudLikedAt = (item.likedAtMs ?: updatedMs).coerceAtLeast(1L)
            val cloudDislikedAt = (item.dislikedAtMs ?: updatedMs).coerceAtLeast(1L)
            val (resolvedCloudLiked, resolvedCloudDisliked) = FirestoreLibraryRepository.resolveLikeDislike(
                liked = item.liked,
                likedAtMs = cloudLikedAt,
                disliked = item.disliked,
                dislikedAtMs = cloudDislikedAt
            )
            if (resolvedCloudLiked && vid !in existingLikes) {
                val localDislike = existingDislikes[vid]
                if (localDislike == null || cloudLikedAt >= localDislike.dislikedAt) {
                    if (localDislike != null) {
                        dao.deleteDislike(vid)
                    }
                    dao.upsertLike(
                        LikedVideoEntity(
                            videoId = vid,
                            title = item.title,
                            channel = item.channel,
                            thumbnail = item.thumbnail,
                            likedAt = cloudLikedAt
                        )
                    )
                }
            }
            if (resolvedCloudDisliked && vid !in existingDislikes) {
                val localLike = existingLikes[vid]
                if (localLike == null || cloudDislikedAt > localLike.likedAt) {
                    if (localLike != null) {
                        dao.deleteLike(vid)
                    }
                    dao.upsertDislike(
                        DislikedVideoEntity(
                            videoId = vid,
                            dislikedAt = cloudDislikedAt
                        )
                    )
                }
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
        val now = clockMs()
        val existing = dao.getHistoryByVideoId(videoId)
        val safeProgress = when {
            progress != null -> if (progress.isFinite()) progress.coerceIn(0f, 1f) else (existing?.progress ?: 0f)
            else -> existing?.progress ?: 0f
        }
        dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
        dao.upsertHistory(HistoryEntity(videoId, meta.title, meta.channel, meta.thumbnail, safeProgress, now))
        dao.pruneHistory()
        dao.pruneVideoCatalog()
        val syncActiveNow = isCloudSyncActive()
        val offlineNow = isOffline()
        if (hasCloudHistoryWriter() && (syncActiveNow || (offlineNow && canQueueOfflineCloudHistory()))) {
            val uid = activeCloudUid()?.takeIf { it.isNotBlank() } ?: return
            val key = CloudHistoryQueueLogic.mutationKey(uid, videoId)
            if (offlineNow || !syncActiveNow) {
                val existingPending = dao.getPendingMutationByKey(key)
                val attempts = if (existingPending?.secondaryId == uid) existingPending.attempts else 0
                dao.upsertPendingMutation(
                    PendingSyncMutationEntity(
                        key = key,
                        type = PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS,
                        targetId = videoId,
                        secondaryId = uid,
                        payload = safeProgress.toString(),
                        title = meta.title,
                        channel = meta.channel,
                        thumbnail = meta.thumbnail,
                        createdAt = now,
                        attempts = attempts
                    )
                )
                cloudHistoryNextRetryAtMs[key] = now + CloudHistoryQueueLogic.computeBackoffDelayMs(attempts)
                return
            }
            val result = try {
                withTimeoutOrNull(CLOUD_HISTORY_WRITE_TIMEOUT_MS) {
                    writeCloudHistoryProgress(
                        videoId,
                        meta.title,
                        meta.channel,
                        meta.thumbnail,
                        safeProgress,
                        now
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            }
            when {
                result != null && result.isSuccess -> {
                    val pending = dao.getPendingMutationByKey(key)
                    if (pending != null && pending.createdAt <= now) {
                        dao.deletePendingMutation(key)
                        cloudHistoryNextRetryAtMs.remove(key)
                    }
                    _cloudHistorySyncError.value = null
                    backgroundScope?.launch {
                        flushPendingCloudHistoryMutations(activeUid = uid, ignoreBackoff = false)
                    }
                }
                else -> {
                    val err = result?.exceptionOrNull()
                    val shouldRetry = err == null || CloudHistoryQueueLogic.isRetryableError(err)
                    val existingPending = dao.getPendingMutationByKey(key)
                    val nextAttempts = if (existingPending?.secondaryId == uid) existingPending.attempts + 1 else 0
                    if (!shouldRetry || nextAttempts >= CloudHistoryQueueLogic.MAX_RETRY_ATTEMPTS) {
                        if (existingPending != null && existingPending.createdAt <= now) {
                            dao.deletePendingMutation(key)
                            cloudHistoryNextRetryAtMs.remove(key)
                        }
                        _cloudHistorySyncError.value = "Couldn't back up watch progress for some videos."
                        android.util.Log.w(
                            "LibraryRepository",
                            "Dropped cloud history progress for $videoId: ${err?.message ?: "max retries reached"}"
                        )
                    } else {
                        dao.upsertPendingMutation(
                            PendingSyncMutationEntity(
                                key = key,
                                type = PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS,
                                targetId = videoId,
                                secondaryId = uid,
                                payload = safeProgress.toString(),
                                title = meta.title,
                                channel = meta.channel,
                                thumbnail = meta.thumbnail,
                                createdAt = now,
                                attempts = nextAttempts
                            )
                        )
                        cloudHistoryNextRetryAtMs[key] =
                            now + CloudHistoryQueueLogic.computeBackoffDelayMs(nextAttempts)
                        android.util.Log.w(
                            "LibraryRepository",
                            "Cloud history progress sync queued for $videoId: ${err?.message ?: err?.javaClass?.simpleName ?: "timeout"}"
                        )
                    }
                }
            }
        }
    }

    suspend fun flushPendingCloudHistoryMutations(
        activeUid: String,
        ignoreBackoff: Boolean = false
    ): Int {
        if (!hasCloudHistoryWriter() || !isCloudSyncActive() || activeUid.isBlank()) return 0
        if (isOffline()) return 0
        return cloudHistoryFlushMutex.withLock {
            val pending = dao.getAllPendingMutationsOnce()
                .filter { it.type == PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS }
            if (pending.isEmpty()) {
                _cloudHistorySyncError.value = null
                return@withLock 0
            }
            val now = clockMs()
            var flushed = 0
            var droppedAny = false
            for (mutation in pending) {
                val ownerUid = mutation.secondaryId?.takeIf { it.isNotBlank() }
                if (ownerUid != null && ownerUid != activeUid) {
                    continue
                }
                val retryAfter = cloudHistoryNextRetryAtMs[mutation.key] ?: 0L
                if (!ignoreBackoff && now < retryAfter) {
                    continue
                }
                val progress = mutation.payload.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                val result = try {
                    withTimeoutOrNull(CLOUD_HISTORY_WRITE_TIMEOUT_MS) {
                        writeCloudHistoryProgress(
                            videoId = mutation.targetId,
                            title = mutation.title,
                            channel = mutation.channel,
                            thumbnail = mutation.thumbnail,
                            progress = progress,
                            lastWatchedAtMs = mutation.createdAt
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                }
                val latest = dao.getPendingMutationByKey(mutation.key)
                if (result != null && result.isSuccess) {
                    if (latest != null && latest.createdAt <= mutation.createdAt) {
                        dao.deletePendingMutation(mutation.key)
                        cloudHistoryNextRetryAtMs.remove(mutation.key)
                    }
                    flushed++
                } else {
                    if (latest == null) {
                        cloudHistoryNextRetryAtMs.remove(mutation.key)
                        continue
                    }
                    val err = result?.exceptionOrNull()
                    val nextAttempts = latest.attempts + 1
                    val retryable = err == null || CloudHistoryQueueLogic.isRetryableError(err)
                    if (!retryable || nextAttempts >= CloudHistoryQueueLogic.MAX_RETRY_ATTEMPTS) {
                        if (latest.createdAt <= mutation.createdAt) {
                            dao.deletePendingMutation(mutation.key)
                            cloudHistoryNextRetryAtMs.remove(mutation.key)
                            droppedAny = true
                        }
                        android.util.Log.w(
                            "LibraryRepository",
                            "Dropped cloud history mutation ${mutation.targetId}: ${err?.message ?: "max retries reached"}"
                        )
                    } else if (latest.createdAt <= mutation.createdAt) {
                        dao.upsertPendingMutation(latest.copy(attempts = nextAttempts))
                        cloudHistoryNextRetryAtMs[mutation.key] =
                            clockMs() + CloudHistoryQueueLogic.computeBackoffDelayMs(nextAttempts)
                    }
                }
            }
            if (droppedAny) {
                _cloudHistorySyncError.value = "Couldn't back up watch progress for some videos."
            } else if (flushed > 0) {
                _cloudHistorySyncError.value = null
            }
            flushed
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
            dao.deleteDislike(videoId)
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

    suspend fun isVideoLiked(videoId: String): Boolean =
        dao.getLikeByVideoId(videoId) != null

    suspend fun isVideoDisliked(videoId: String): Boolean =
        dao.getDislikeByVideoId(videoId) != null

    suspend fun isVideoSaved(videoId: String): Boolean =
        dao.getSaveByVideoId(videoId) != null

    suspend fun setDisliked(videoId: String, disliked: Boolean, meta: LocalVideoMetadata? = null) {
        val now = System.currentTimeMillis()
        if (disliked) {
            if (meta != null) {
                dao.upsertVideoCatalog(VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now))
            }
            dao.deleteLike(videoId)
            dao.upsertDislike(DislikedVideoEntity(videoId = videoId, dislikedAt = now))
        } else {
            dao.deleteDislike(videoId)
        }
        if (cloudSync != null && isCloudSyncActive()) {
            cloudSync.setVideoDisliked(
                videoId = videoId,
                title = meta?.title.orEmpty(),
                channel = meta?.channel.orEmpty(),
                thumbnail = meta?.thumbnail.orEmpty(),
                disliked = disliked,
                dislikedAtMs = now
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

    suspend fun updatePlaylistMetadata(
        playlistId: String,
        name: String,
        isPrivate: Boolean,
        source: String,
        remoteId: String?,
        syncedAt: Long?
    ) {
        dao.updatePlaylistMetadata(
            playlistId = playlistId,
            name = name,
            isPrivate = isPrivate,
            source = source,
            remoteId = remoteId,
            syncedAt = syncedAt
        )
        syncPlaylistToCloud(playlistId)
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
            for (chunk in subs.chunked(25)) {
                for (sub in chunk) {
                    cloudSync.upsertSubscription(sub)
                }
                kotlinx.coroutines.yield()
            }
        }
    }

    suspend fun replaceRemoteSubscriptionsLocal(subs: List<SubscriptionEntity>) {
        dao.replaceRemoteSubscriptions(subs)
    }

    suspend fun replaceRemotePlaylists(
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        catalog: List<VideoCatalogEntity>
    ) {
        dao.replaceRemotePlaylists(playlists, items, catalog)
        if (cloudSync != null && isCloudSyncActive()) {
            val grouped = items.groupBy { it.playlistId }
            for (chunk in playlists.chunked(15)) {
                for (pl in chunk) {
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
                kotlinx.coroutines.yield()
            }
        }
    }

    suspend fun replaceRemotePlaylistsLocal(
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        catalog: List<VideoCatalogEntity>
    ) {
        dao.replaceRemotePlaylists(playlists, items, catalog)
    }

    suspend fun applyPendingMutationLocally(mutation: PendingSyncMutationEntity) {
        when (mutation.type) {
            PendingSyncMutationEntity.TYPE_SUBSCRIBE -> {
                dao.upsertSubscription(
                    SubscriptionEntity(
                        channelId = mutation.targetId,
                        name = mutation.title.ifBlank { mutation.targetId },
                        thumbnail = mutation.thumbnail,
                        subscribedAt = mutation.createdAt,
                        source = PlaylistEntity.SOURCE_LOCAL,
                        remoteSubscriptionId = null,
                        isLocal = true,
                        isRemote = false
                    )
                )
            }
            PendingSyncMutationEntity.TYPE_UNSUBSCRIBE -> {
                dao.deleteSubscription(mutation.targetId)
            }
            PendingSyncMutationEntity.TYPE_ADD_PLAYLIST_ITEM -> {
                val localPlId = mutation.payload.ifBlank {
                    mutation.secondaryId?.takeIf { it.isNotBlank() }?.let { "yt-$it" }.orEmpty()
                }
                if (localPlId.isNotBlank() && dao.getPlaylistById(localPlId) != null) {
                    if (mutation.title.isNotBlank()) {
                        dao.upsertVideoCatalog(
                            VideoCatalogEntity(
                                videoId = mutation.targetId,
                                title = mutation.title,
                                channel = mutation.channel,
                                thumbnail = mutation.thumbnail,
                                updatedAt = mutation.createdAt
                            )
                        )
                    }
                    if (dao.getPlaylistItem(localPlId, mutation.targetId) == null) {
                        dao.addVideoToPlaylist(
                            PlaylistItemEntity(
                                playlistId = localPlId,
                                videoId = mutation.targetId,
                                position = mutation.createdAt,
                                remoteItemId = null
                            )
                        )
                    }
                }
            }
            PendingSyncMutationEntity.TYPE_REMOVE_PLAYLIST_ITEM -> {
                val localPlId = mutation.secondaryId?.takeIf { it.isNotBlank() }?.let { "yt-$it" }.orEmpty()
                if (localPlId.isNotBlank()) {
                    dao.removeVideoFromPlaylist(localPlId, mutation.targetId)
                }
            }
        }
    }

    suspend fun mirrorRemoteStateToCloud(
        subs: List<SubscriptionEntity>,
        playlists: List<PlaylistEntity>,
        items: List<PlaylistItemEntity>,
        newlyLiked: List<LikedVideoEntity>,
        removedLikedIds: Set<String>
    ): String? {
        if (cloudSync == null || !isCloudSyncActive()) return null
        return try {
            var hadFailure = false
            for (chunk in subs.chunked(25)) {
                if (!isCloudSyncActive()) return null
                for (sub in chunk) {
                    if (cloudSync.upsertSubscription(sub).isFailure) hadFailure = true
                }
                kotlinx.coroutines.yield()
            }
            val grouped = items.groupBy { it.playlistId }
            for (chunk in playlists.chunked(15)) {
                if (!isCloudSyncActive()) return null
                for (pl in chunk) {
                    val result = cloudSync.upsertPlaylist(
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
                    if (result.isFailure) hadFailure = true
                }
                kotlinx.coroutines.yield()
            }
            for (chunk in newlyLiked.chunked(25)) {
                if (!isCloudSyncActive()) return null
                for (item in chunk) {
                    val result = cloudSync.setVideoLiked(
                        videoId = item.videoId,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        liked = true,
                        likedAtMs = item.likedAt
                    )
                    if (result.isFailure) hadFailure = true
                }
                kotlinx.coroutines.yield()
            }
            for (removedId in removedLikedIds) {
                if (!isCloudSyncActive()) return null
                if (cloudSync.setVideoLiked(removedId, "", "", "", liked = false, likedAtMs = System.currentTimeMillis()).isFailure) {
                    hadFailure = true
                }
            }
            if (hadFailure) "Cloud Backup couldn't mirror every item right now." else null
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
            "Cloud Backup couldn't mirror every item right now."
        }
    }

    val pendingMutationCount: Flow<Int> = dao.observePendingMutationCount()

    val pendingCloudHistoryCount: Flow<Int> =
        dao.observePendingMutationCountByType(PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS)

    val pendingYouTubeMutationCount: Flow<Int> =
        dao.observePendingMutationCountExcludingType(PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS)

    suspend fun getPendingMutations(): List<PendingSyncMutationEntity> =
        dao.getAllPendingMutationsOnce()

    suspend fun enqueuePendingMutation(mutation: PendingSyncMutationEntity) {
        dao.upsertPendingMutation(mutation)
    }

    suspend fun deletePendingMutation(key: String) {
        dao.deletePendingMutation(key)
    }

    suspend fun mergeLikedVideosFromYouTubeLocal(
        items: List<LikedVideoEntity>,
        skipVideoIds: Set<String> = emptySet(),
        removedRemoteIds: Set<String> = emptySet()
    ): Pair<List<LikedVideoEntity>, Set<String>> {
        val filtered = if (skipVideoIds.isEmpty()) items else items.filter { it.videoId !in skipVideoIds }
        val filteredRemoved = if (skipVideoIds.isEmpty()) removedRemoteIds else removedRemoteIds - skipVideoIds
        if (filtered.isEmpty() && filteredRemoved.isEmpty()) return emptyList<LikedVideoEntity>() to emptySet()
        val newlyAdded = dao.mergeLikedVideosFromYouTube(filtered, filteredRemoved)
        return newlyAdded to filteredRemoved
    }

    suspend fun mergeLikedVideosFromYouTube(
        items: List<LikedVideoEntity>,
        skipVideoIds: Set<String> = emptySet()
    ): Int {
        val (newlyAdded, _) = mergeLikedVideosFromYouTubeLocal(items, skipVideoIds)
        if (newlyAdded.isNotEmpty() && cloudSync != null && isCloudSyncActive()) {
            for (chunk in newlyAdded.chunked(25)) {
                for (item in chunk) {
                    cloudSync.setVideoLiked(
                        videoId = item.videoId,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        liked = true,
                        likedAtMs = item.likedAt
                    )
                }
                kotlinx.coroutines.yield()
            }
        }
        return items.count { it.videoId !in skipVideoIds }
    }

    suspend fun mirrorLikedPlaylistItemLocally(
        videoId: String,
        meta: LocalVideoMetadata?,
        liked: Boolean
    ) {
        val likedPlaylistId = PlaylistModel.LIKED_VIDEOS_LOCAL_ID
        if (liked) {
            val now = System.currentTimeMillis()
            if (dao.getPlaylistById(likedPlaylistId) == null) {
                dao.insertPlaylist(
                    PlaylistEntity(
                        id = likedPlaylistId,
                        name = "Liked Videos",
                        isPrivate = true,
                        createdAt = now,
                        source = PlaylistEntity.SOURCE_YOUTUBE,
                        remoteId = "LL",
                        syncedAt = now
                    )
                )
            }
            if (meta != null) {
                dao.upsertVideoCatalog(
                    VideoCatalogEntity(videoId, meta.title, meta.channel, meta.thumbnail, now)
                )
            }
            val existing = dao.getPlaylistItem(likedPlaylistId, videoId)
            if (existing == null) {
                val minPos = dao.getPlaylistItemsForPlaylist(likedPlaylistId).minOfOrNull { it.position } ?: 1L
                dao.addVideoToPlaylist(
                    PlaylistItemEntity(
                        playlistId = likedPlaylistId,
                        videoId = videoId,
                        position = minPos - 1L,
                        remoteItemId = null
                    )
                )
                syncPlaylistToCloud(likedPlaylistId)
            }
        } else {
            val existing = dao.getPlaylistItem(likedPlaylistId, videoId)
            if (existing != null) {
                dao.removeVideoFromPlaylist(likedPlaylistId, videoId)
                syncPlaylistToCloud(likedPlaylistId)
            }
        }
    }

    suspend fun clearRemoteAccountCache(
        clearSyncedLikes: Boolean = false,
        clearHistory: Boolean = false,
        clearDislikes: Boolean = false
    ) {
        dao.clearRemoteAccountCache(
            clearSyncedLikes = clearSyncedLikes,
            clearWatchHistory = clearHistory,
            clearDislikedVideos = clearDislikes
        )
        cloudHistoryNextRetryAtMs.clear()
        _cloudHistorySyncError.value = null
    }

    suspend fun clearLocalPersonalLibraryForAccountSwitch() {
        dao.clearLocalPersonalLibraryForAccountSwitch()
        cloudHistoryNextRetryAtMs.clear()
        _cloudHistorySyncError.value = null
    }

    suspend fun removeHistoryItem(videoId: String): Boolean =
        dao.deleteHistoryItem(videoId) > 0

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
        val dislikes = dao.getDislikesOnce().map {
            BackupVideoEntry(it.videoId, "", "", "", it.dislikedAt)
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
            history = hist,
            dislikes = dislikes
        )
    }

    suspend fun importBackupMerge(payload: HampVidBackupPayload): BackupImportSummary =
        dao.mergeBackupPayload(payload)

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

    companion object {
        private const val CLOUD_HISTORY_WRITE_TIMEOUT_MS = 6_000L
    }
}

data class CloudUploadSnapshot(
    val history: List<HistoryEntity>,
    val likedIds: Set<String>,
    val savedIds: Set<String>,
    val playlists: List<PlaylistModel>,
    val subscriptions: List<SubscriptionEntity>,
    val catalog: Map<String, LocalVideoMetadata>,
    val dislikedIds: Set<String> = emptySet(),
    val likedAtById: Map<String, Long> = emptyMap(),
    val dislikedAtById: Map<String, Long> = emptyMap()
)
