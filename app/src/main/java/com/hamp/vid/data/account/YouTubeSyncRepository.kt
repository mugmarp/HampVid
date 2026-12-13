package com.hamp.vid.data.account

import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.PlaylistItemEntity
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.db.VideoCatalogEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SyncSummary(
    val subscriptionCount: Int,
    val playlistCount: Int,
    val playlistItemCount: Int
)

class YouTubeSyncRepository(
    val authManager: GoogleAuthManager,
    private val api: YouTubeAccountApi,
    private val libraryRepository: LibraryRepository
) {
    private val syncMutex = Mutex()

    private suspend fun activeTokenOrNull(): String? {
        return authManager.currentAccessToken() ?: authManager.tryRefreshSilentAccessToken()
    }

    suspend fun syncAll(tokenOverride: String? = null): Result<SyncSummary> = syncMutex.withLock {
        val token = tokenOverride ?: activeTokenOrNull()
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Sign in and authorize YouTube access to sync."))
        }
        authManager.markSyncing(true, "Syncing YouTube subscriptions & playlists…")
        return try {
            val remoteSubs = api.fetchSubscriptions(token)
            val remotePlaylists = api.fetchPlaylistsWithItems(token)
            val now = System.currentTimeMillis()

            val subEntities = remoteSubs.mapIndexed { idx, sub ->
                SubscriptionEntity(
                    channelId = sub.channelId,
                    name = sub.title,
                    thumbnail = sub.thumbnail,
                    subscribedAt = now - idx,
                    source = PlaylistEntity.SOURCE_YOUTUBE,
                    remoteSubscriptionId = sub.subscriptionId
                )
            }
            libraryRepository.replaceRemoteSubscriptions(subEntities)

            val plEntities = mutableListOf<PlaylistEntity>()
            val plItemEntities = mutableListOf<PlaylistItemEntity>()
            val catalogEntries = mutableMapOf<String, VideoCatalogEntity>()

            remotePlaylists.forEachIndexed { idx, pl ->
                val localPlId = "yt-${pl.playlistId}"
                plEntities.add(
                    PlaylistEntity(
                        id = localPlId,
                        name = pl.title,
                        isPrivate = pl.isPrivate,
                        createdAt = now - idx,
                        source = PlaylistEntity.SOURCE_YOUTUBE,
                        remoteId = pl.playlistId,
                        syncedAt = now
                    )
                )
                pl.items.forEach { item ->
                    plItemEntities.add(
                        PlaylistItemEntity(
                            playlistId = localPlId,
                            videoId = item.videoId,
                            position = item.position,
                            remoteItemId = item.playlistItemId
                        )
                    )
                    catalogEntries[item.videoId] = VideoCatalogEntity(
                        videoId = item.videoId,
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail,
                        updatedAt = now
                    )
                }
            }

            libraryRepository.replaceRemotePlaylists(
                playlists = plEntities,
                items = plItemEntities,
                catalog = catalogEntries.values.toList()
            )

            val summary = SyncSummary(
                subscriptionCount = subEntities.size,
                playlistCount = plEntities.size,
                playlistItemCount = plItemEntities.size
            )
            authManager.markSyncSuccess(
                "Synced ${summary.subscriptionCount} subscriptions & ${summary.playlistCount} playlists"
            )
            Result.success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(expired.message ?: "YouTube session expired.", expired = true)
            Result.failure(expired)
        } catch (err: Exception) {
            authManager.markSyncError(err.message ?: "YouTube sync failed.")
            Result.failure(err)
        }
    }

    suspend fun toggleSubscriptionWithSync(
        channelId: String,
        name: String,
        thumbnail: String,
        currentlySubscribed: Boolean
    ): Result<String> {
        val rawTrimmed = channelId.trim()
        val canonicalOrRaw = YouTubeAccountApi.extractCanonicalChannelIdOrNull(rawTrimmed) ?: rawTrimmed
        if (canonicalOrRaw.isBlank()) {
            return Result.failure(IllegalArgumentException("Channel identifier is missing."))
        }

        val existingSub = libraryRepository.getSubscription(canonicalOrRaw)
            ?: if (canonicalOrRaw != rawTrimmed) libraryRepository.getSubscription(rawTrimmed) else null
        val token = activeTokenOrNull()

        if (currentlySubscribed) {
            if (token.isNullOrBlank()) {
                if (authManager.state.value.isSignedIn && existingSub?.isRemote == true) {
                    return Result.failure(
                        IllegalStateException("Authorize YouTube sync to unsubscribe from a synced channel.")
                    )
                }
                removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                return Result.success("Unsubscribed locally")
            }

            return try {
                val resolvedId = api.resolveChannelId(token, existingSub?.channelId ?: canonicalOrRaw)
                if (resolvedId == null) {
                    removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                    return Result.success("Unsubscribed locally")
                }
                try {
                    api.unsubscribe(
                        accessToken = token,
                        subscriptionId = existingSub?.remoteSubscriptionId,
                        channelId = resolvedId
                    )
                } catch (apiErr: YouTubeApiException) {
                    if (apiErr.code != 404) throw apiErr
                }
                removeSubscriptionRows(resolvedId, canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                Result.success("Unsubscribed on YouTube & device")
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
                Result.failure(expired)
            } catch (err: Exception) {
                if (existingSub?.isRemote == true) {
                    authManager.markSyncError(err.message ?: "Could not unsubscribe on YouTube.")
                    Result.failure(err)
                } else {
                    removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                    Result.success("Unsubscribed locally")
                }
            }
        }

        val now = System.currentTimeMillis()
        val cleanName = name.ifBlank { canonicalOrRaw }

        if (token.isNullOrBlank()) {
            val localEntity = SubscriptionEntity(
                channelId = canonicalOrRaw,
                name = cleanName,
                thumbnail = thumbnail,
                subscribedAt = existingSub?.subscribedAt ?: now,
                source = PlaylistEntity.SOURCE_LOCAL,
                remoteSubscriptionId = null,
                isLocal = true,
                isRemote = false
            )
            libraryRepository.mergeChannelSubscriptionId(existingSub?.channelId ?: rawTrimmed, localEntity)
            return Result.success("Subscribed locally")
        }

        return try {
            val resolvedId = api.resolveChannelId(token, canonicalOrRaw)
            if (resolvedId == null) {
                val localEntity = SubscriptionEntity(
                    channelId = canonicalOrRaw,
                    name = cleanName,
                    thumbnail = thumbnail,
                    subscribedAt = existingSub?.subscribedAt ?: now,
                    source = PlaylistEntity.SOURCE_LOCAL,
                    remoteSubscriptionId = null,
                    isLocal = true,
                    isRemote = false
                )
                libraryRepository.mergeChannelSubscriptionId(existingSub?.channelId ?: rawTrimmed, localEntity)
                return Result.success("Subscribed locally (channel ID could not be matched to YouTube)")
            }

            val remoteSub = try {
                api.subscribe(token, resolvedId)
            } catch (apiErr: YouTubeApiException) {
                if (apiErr.reason == "subscriptionDuplicate") {
                    val remoteId = runCatching { api.findSubscriptionIdForChannel(token, resolvedId) }.getOrNull()
                    RemoteSubscription(
                        subscriptionId = remoteId ?: existingSub?.remoteSubscriptionId.orEmpty(),
                        channelId = resolvedId,
                        title = cleanName,
                        thumbnail = thumbnail
                    )
                } else {
                    throw apiErr
                }
            }

            val syncedEntity = SubscriptionEntity(
                channelId = resolvedId,
                name = remoteSub.title.ifBlank { cleanName },
                thumbnail = remoteSub.thumbnail.ifBlank { thumbnail },
                subscribedAt = existingSub?.subscribedAt ?: now,
                source = PlaylistEntity.SOURCE_YOUTUBE,
                remoteSubscriptionId = remoteSub.subscriptionId.takeIf { it.isNotBlank() },
                isLocal = existingSub?.isLocal ?: false,
                isRemote = true
            )
            libraryRepository.mergeChannelSubscriptionId(existingSub?.channelId ?: canonicalOrRaw, syncedEntity)
            if (rawTrimmed != resolvedId && rawTrimmed != existingSub?.channelId) {
                libraryRepository.deleteSubscription(rawTrimmed)
            }
            Result.success("Subscribed on YouTube & device")
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            saveLocalSubscriptionFallback(canonicalOrRaw, rawTrimmed, cleanName, thumbnail, existingSub, now)
            authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
            Result.failure(expired)
        } catch (err: Exception) {
            saveLocalSubscriptionFallback(canonicalOrRaw, rawTrimmed, cleanName, thumbnail, existingSub, now)
            authManager.markSyncError(err.message ?: "Could not sync subscription.")
            Result.failure(err)
        }
    }

    private suspend fun removeSubscriptionRows(vararg ids: String?) {
        ids.filterNotNull().distinct().forEach { id ->
            if (id.isNotBlank()) libraryRepository.deleteSubscription(id)
        }
    }

    private suspend fun saveLocalSubscriptionFallback(
        canonicalOrRaw: String,
        rawTrimmed: String,
        cleanName: String,
        thumbnail: String,
        existingSub: SubscriptionEntity?,
        now: Long
    ) {
        val fallback = SubscriptionEntity(
            channelId = existingSub?.channelId ?: canonicalOrRaw,
            name = cleanName,
            thumbnail = thumbnail,
            subscribedAt = existingSub?.subscribedAt ?: now,
            source = PlaylistEntity.SOURCE_LOCAL,
            remoteSubscriptionId = null,
            isLocal = true,
            isRemote = existingSub?.isRemote ?: false
        )
        libraryRepository.mergeChannelSubscriptionId(existingSub?.channelId ?: rawTrimmed, fallback)
    }

    suspend fun createPlaylist(
        name: String,
        syncToYouTube: Boolean,
        isPrivate: Boolean = true
    ): Result<String> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Playlist name cannot be empty."))
        }
        val token = if (syncToYouTube) activeTokenOrNull() else null
        if (!syncToYouTube || token.isNullOrBlank()) {
            val localId = libraryRepository.createPlaylist(cleanName)
                ?: return Result.failure(IllegalStateException("Could not save local playlist."))
            return Result.success(localId)
        }
        return try {
            val created = api.createPlaylist(token, cleanName, isPrivate = isPrivate)
            val id = libraryRepository.upsertSyncedPlaylist(
                remoteId = created.playlistId,
                name = created.title,
                isPrivate = created.isPrivate
            )
            Result.success(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
            Result.failure(expired)
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun pushLocalPlaylistToYouTube(localPlaylistId: String): Result<String> = syncMutex.withLock {
        val token = activeTokenOrNull()
            ?: return Result.failure(IllegalStateException("Sign in and authorize YouTube access first."))
        val localPlaylist = libraryRepository.getPlaylist(localPlaylistId)
            ?: return Result.failure(IllegalStateException("Playlist no longer exists."))
        if (localPlaylist.source == PlaylistEntity.SOURCE_YOUTUBE && localPlaylist.remoteId != null) {
            return Result.success(localPlaylistId)
        }
        return try {
            val remotePlaylistId = localPlaylist.remoteId?.takeIf { it.isNotBlank() } ?: run {
                val created = api.createPlaylist(token, localPlaylist.name, isPrivate = localPlaylist.isPrivate)
                libraryRepository.savePlaylistRemoteId(localPlaylistId, created.playlistId)
                created.playlistId
            }
            val items = libraryRepository.getPlaylistItems(localPlaylistId)
            val remoteItemMap = mutableMapOf<String, String>()
            for (item in items) {
                val existingItemId = item.remoteItemId?.takeIf { it.isNotBlank() }
                if (existingItemId != null) {
                    remoteItemMap[item.videoId] = existingItemId
                } else {
                    val added = api.addVideoToPlaylist(token, remotePlaylistId, item.videoId)
                    libraryRepository.savePlaylistItemRemoteId(localPlaylistId, item.videoId, added.playlistItemId)
                    remoteItemMap[item.videoId] = added.playlistItemId
                }
            }
            val newId = libraryRepository.promoteLocalPlaylistToSynced(
                localPlaylistId = localPlaylistId,
                remoteId = remotePlaylistId,
                remoteItemIds = remoteItemMap
            )
            Result.success(newId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
            Result.failure(expired)
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun deletePlaylistWithSync(playlistId: String): Result<String> {
        val playlist = libraryRepository.getPlaylist(playlistId)
        val remoteId = playlist?.remoteId
        val token = activeTokenOrNull()

        if (remoteId != null && !token.isNullOrBlank()) {
            try {
                api.deletePlaylist(token, remoteId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
                return Result.failure(expired)
            } catch (apiErr: YouTubeApiException) {
                if (apiErr.code != 404) return Result.failure(apiErr)
            } catch (err: Exception) {
                return Result.failure(err)
            }
        }
        libraryRepository.deletePlaylist(playlistId)
        return Result.success(
            if (remoteId != null && !token.isNullOrBlank()) "Deleted from YouTube & device"
            else "Deleted local playlist"
        )
    }

    suspend fun addVideoToPlaylistWithSync(
        playlistId: String,
        videoId: String,
        meta: LocalVideoMetadata?
    ): Result<String> {
        val playlist = libraryRepository.getPlaylist(playlistId)
        val remoteId = playlist?.remoteId
        val token = activeTokenOrNull()
        var remoteItemId: String? = null
        var remoteSynced = false

        if (remoteId != null && !token.isNullOrBlank()) {
            try {
                val added = api.addVideoToPlaylist(token, remoteId, videoId)
                remoteItemId = added.playlistItemId
                remoteSynced = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
                return Result.failure(expired)
            } catch (err: Exception) {
                return Result.failure(err)
            }
        }

        libraryRepository.addVideoToPlaylist(
            playlistId = playlistId,
            videoId = videoId,
            meta = meta,
            remoteItemId = remoteItemId
        )
        return Result.success(if (remoteSynced) "Added to YouTube playlist" else "Added to playlist")
    }

    suspend fun removeVideoFromPlaylistWithSync(
        playlistId: String,
        videoId: String
    ): Result<String> {
        val playlist = libraryRepository.getPlaylist(playlistId)
        val item = libraryRepository.getPlaylistItem(playlistId, videoId)
        val remoteId = playlist?.remoteId
        val token = activeTokenOrNull()
        var remoteSynced = false

        if (remoteId != null && !token.isNullOrBlank()) {
            try {
                api.removeVideoFromPlaylist(
                    accessToken = token,
                    playlistId = remoteId,
                    videoId = videoId,
                    playlistItemId = item?.remoteItemId
                )
                remoteSynced = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
                return Result.failure(expired)
            } catch (apiErr: YouTubeApiException) {
                if (apiErr.code != 404) return Result.failure(apiErr)
            } catch (err: Exception) {
                return Result.failure(err)
            }
        }

        libraryRepository.removeVideoFromPlaylist(playlistId, videoId)
        return Result.success(if (remoteSynced) "Removed from YouTube playlist" else "Removed from playlist")
    }

    suspend fun signOutAndClearRemoteCache() {
        authManager.signOut()
        libraryRepository.clearRemoteAccountCache()
    }
}
