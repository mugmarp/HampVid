package com.hamp.vid.data.account

import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.PlaylistItemEntity
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.db.VideoCatalogEntity
import kotlinx.coroutines.CancellationException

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
    private suspend fun activeTokenOrNull(): String? {
        return authManager.currentAccessToken() ?: authManager.tryRefreshSilentAccessToken()
    }

    suspend fun syncAll(tokenOverride: String? = null): Result<SyncSummary> {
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
        val existingSub = libraryRepository.getSubscription(channelId)
        libraryRepository.toggleSubscription(
            channelId = channelId,
            name = name,
            thumbnail = thumbnail,
            currentlySubscribed = currentlySubscribed
        )

        val token = activeTokenOrNull()
        if (token.isNullOrBlank()) {
            return Result.success(
                if (currentlySubscribed) "Unsubscribed locally" else "Subscribed locally"
            )
        }

        return try {
            val resolvedId = api.resolveChannelId(token, channelId)
            if (resolvedId == null) {
                return Result.success(
                    if (currentlySubscribed) "Unsubscribed locally" else "Subscribed locally (channel ID could not be matched to YouTube)"
                )
            }
            if (currentlySubscribed) {
                api.unsubscribe(
                    accessToken = token,
                    subscriptionId = existingSub?.remoteSubscriptionId,
                    channelId = resolvedId
                )
                Result.success("Unsubscribed on YouTube & device")
            } else {
                val created = api.subscribe(token, resolvedId)
                libraryRepository.upsertSubscriptionDirect(
                    SubscriptionEntity(
                        channelId = channelId,
                        name = created.title.ifBlank { name },
                        thumbnail = created.thumbnail.ifBlank { thumbnail },
                        subscribedAt = System.currentTimeMillis(),
                        source = PlaylistEntity.SOURCE_YOUTUBE,
                        remoteSubscriptionId = created.subscriptionId
                    )
                )
                Result.success("Subscribed on YouTube & device")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(expired.message ?: "Session expired.", expired = true)
            Result.failure(expired)
        } catch (err: Exception) {
            authManager.markSyncError(err.message ?: "Could not sync subscription.")
            Result.failure(err)
        }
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

    suspend fun pushLocalPlaylistToYouTube(localPlaylistId: String): Result<String> {
        val token = activeTokenOrNull()
            ?: return Result.failure(IllegalStateException("Sign in and authorize YouTube access first."))
        val localPlaylist = libraryRepository.getPlaylist(localPlaylistId)
            ?: return Result.failure(IllegalStateException("Playlist no longer exists."))
        if (localPlaylist.remoteId != null) {
            return Result.success(localPlaylistId)
        }
        return try {
            val created = api.createPlaylist(token, localPlaylist.name, isPrivate = localPlaylist.isPrivate)
            val items = libraryRepository.getPlaylistItems(localPlaylistId)
            val remoteItemMap = mutableMapOf<String, String>()
            for (item in items) {
                val added = api.addVideoToPlaylist(token, created.playlistId, item.videoId)
                remoteItemMap[item.videoId] = added.playlistItemId
            }
            val newId = libraryRepository.promoteLocalPlaylistToSynced(
                localPlaylistId = localPlaylistId,
                remoteId = created.playlistId,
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
