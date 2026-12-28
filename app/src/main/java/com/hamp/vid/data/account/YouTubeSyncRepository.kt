package com.hamp.vid.data.account

import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.cloud.FirestoreLibraryRepository
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.data.db.LikedVideoEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PendingSyncMutationEntity
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.PlaylistItemEntity
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.db.VideoCatalogEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Locale

data class SyncSummary(
    val subscriptionCount: Int,
    val playlistCount: Int,
    val playlistItemCount: Int,
    val likedVideoCount: Int = 0,
    val replayedMutationCount: Int = 0,
    val warnings: List<String> = emptyList()
)

class YouTubeSyncRepository(
    val authManager: GoogleAuthManager,
    private val api: YouTubeAccountApi,
    private val libraryRepository: LibraryRepository,
    private val cloudSync: FirestoreLibraryRepository? = null
) {
    private val syncMutex = Mutex()
    private val dbCommitMutex = Mutex()

    private suspend fun activeTokenOrNull(): String? {
        return authManager.currentAccessToken() ?: authManager.tryRefreshSilentAccessToken()
    }

    private suspend fun <T> executeWithAuthRetry(
        initialToken: String,
        startGen: Long,
        allowRefreshRetry: Boolean = true,
        block: suspend (token: String) -> T
    ): T {
        return try {
            block(initialToken)
        } catch (expired: YouTubeAuthExpiredException) {
            if (!allowRefreshRetry || startGen != authManager.currentSessionGeneration()) {
                throw expired
            }
            val refreshed = authManager.refreshAccessTokenOnExpiry(initialToken) ?: throw expired
            if (refreshed == initialToken || startGen != authManager.currentSessionGeneration()) {
                throw expired
            }
            block(refreshed)
        }
    }

    suspend fun syncAll(tokenOverride: String? = null, silentErrors: Boolean = false): Result<SyncSummary> = syncMutex.withLock {
        val startGen = authManager.currentSessionGeneration()
        val expectedGen = if (tokenOverride == null) startGen else null
        val token = tokenOverride ?: activeTokenOrNull()
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Sign in and authorize YouTube access to sync."))
        }
        authManager.markSyncing(
            syncing = true,
            statusMessage = if (silentErrors) null else "Syncing YouTube subscriptions & playlists…",
            expectedGeneration = expectedGen
        )
        return try {
            val allowRetry = tokenOverride == null
            val (replayedCount, replayWarnings) = replayPendingMutations(
                initialToken = token,
                startGen = startGen,
                allowRefreshRetry = allowRetry
            )
            val syncWarnings = replayWarnings.toMutableList()
            val activeSyncToken = activeTokenOrNull() ?: token

            var likedFetchSucceeded = false
            val (remoteSubs, remotePlaylists, fetchedLikedItems) = executeWithAuthRetry(
                initialToken = activeSyncToken,
                startGen = startGen,
                allowRefreshRetry = allowRetry
            ) { activeToken ->
                val subs = api.fetchSubscriptions(activeToken)
                val playlists = api.fetchPlaylistsWithItems(activeToken).toMutableList()
                val likedItems = try {
                    val fetched = api.fetchLikedVideos(activeToken)
                    likedFetchSucceeded = true
                    fetched
                } catch (ce: CancellationException) {
                    throw ce
                } catch (expired: YouTubeAuthExpiredException) {
                    throw expired
                } catch (err: Exception) {
                    likedFetchSucceeded = false
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.YOUTUBE_SYNC)
                    val friendly = when (mapped.category) {
                        ErrorCategory.QUOTA -> "Liked Videos sync hit a quota limit."
                        ErrorCategory.NETWORK -> "Liked Videos couldn't be refreshed while offline."
                        else -> "Liked Videos couldn't be refreshed right now."
                    }
                    syncWarnings.add(friendly)
                    emptyList()
                }
                if (likedItems.isNotEmpty() && playlists.none { it.playlistId == YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID }) {
                    playlists.add(
                        RemotePlaylist(
                            playlistId = YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID,
                            title = "Liked Videos",
                            isPrivate = true,
                            itemCount = likedItems.size,
                            items = likedItems
                        )
                    )
                }
                Triple(subs, playlists.toList(), likedItems)
            }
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

            val likedVideoEntities = fetchedLikedItems.mapIndexed { idx, item ->
                LikedVideoEntity(
                    videoId = item.videoId,
                    title = item.title,
                    channel = item.channel,
                    thumbnail = item.thumbnail,
                    likedAt = now - idx
                )
            }

            var newlyLikedToMirror: List<LikedVideoEntity> = emptyList()
            var removedLikedToMirror: Set<String> = emptySet()

            val committed = dbCommitMutex.withLock {
                if (expectedGen != null && expectedGen != authManager.currentSessionGeneration()) {
                    false
                } else {
                    val previousRemoteLikedIds = libraryRepository
                        .getPlaylistItems(com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID)
                        .mapTo(HashSet()) { it.videoId }
                    val remainingPending = libraryRepository.getPendingMutations()
                    val stillPendingRateIds = remainingPending
                        .asSequence()
                        .filter { it.type == PendingSyncMutationEntity.TYPE_RATE_VIDEO }
                        .map { it.targetId }
                        .toSet()

                    libraryRepository.replaceRemoteSubscriptionsLocal(subEntities)
                    libraryRepository.replaceRemotePlaylistsLocal(
                        playlists = plEntities,
                        items = plItemEntities,
                        catalog = catalogEntries.values.toList()
                    )
                    // Re-apply still-pending non-rating mutations so transient replay failures never wipe local state.
                    remainingPending
                        .filter {
                            it.type != PendingSyncMutationEntity.TYPE_RATE_VIDEO &&
                                it.type != PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS
                        }
                        .forEach { libraryRepository.applyPendingMutationLocally(it) }

                    val currentRemoteLikedIds = fetchedLikedItems.mapTo(HashSet()) { it.videoId }
                    // Only remove remote unlikes if the full LL list was returned (below the 10-page / 500-item cap).
                    val removedRemoteLikedIds = if (likedFetchSucceeded && fetchedLikedItems.size < LIKED_VIDEOS_PAGE_CAP_ITEMS) {
                        previousRemoteLikedIds - currentRemoteLikedIds
                    } else {
                        emptySet()
                    }
                    if (likedVideoEntities.isNotEmpty() || removedRemoteLikedIds.isNotEmpty()) {
                        val (added, removed) = libraryRepository.mergeLikedVideosFromYouTubeLocal(
                            items = likedVideoEntities,
                            skipVideoIds = stillPendingRateIds,
                            removedRemoteIds = removedRemoteLikedIds
                        )
                        newlyLikedToMirror = added
                        removedLikedToMirror = removed
                    }
                    true
                }
            }
            if (!committed) {
                return Result.failure(IllegalStateException("Signed out while sync was in progress."))
            }

            // Mirror to Firestore outside dbCommitMutex so sign-out and other commits are never blocked.
            val mirrorWarning = libraryRepository.mirrorRemoteStateToCloud(
                subs = subEntities,
                playlists = plEntities,
                items = plItemEntities,
                newlyLiked = newlyLikedToMirror,
                removedLikedIds = removedLikedToMirror
            )
            if (mirrorWarning != null) {
                syncWarnings.add(mirrorWarning)
            }

            val summary = SyncSummary(
                subscriptionCount = subEntities.size,
                playlistCount = plEntities.size,
                playlistItemCount = plItemEntities.size,
                likedVideoCount = likedVideoEntities.size,
                replayedMutationCount = replayedCount,
                warnings = syncWarnings.toList()
            )
            val statusMsg = buildString {
                append("Synced ${summary.subscriptionCount} subscriptions & ${summary.playlistCount} playlists")
                if (summary.replayedMutationCount > 0) {
                    val label = if (summary.replayedMutationCount == 1) "queued change" else "queued changes"
                    append(" · sent ${summary.replayedMutationCount} $label")
                }
                if (summary.warnings.isNotEmpty()) {
                    append(" · ${summary.warnings.first()}")
                }
            }
            authManager.markSyncSuccess(
                statusMsg,
                expectedGeneration = expectedGen
            )
            Result.success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            val mapped = AppErrorMapper.from(expired, context = ErrorContext.YOUTUBE_SYNC)
            authManager.markSyncError(
                mapped.message,
                expired = true,
                expectedGeneration = expectedGen,
                silent = silentErrors,
                errorDetail = mapped
            )
            Result.failure(expired)
        } catch (err: Exception) {
            val mapped = AppErrorMapper.from(err, context = ErrorContext.YOUTUBE_SYNC)
            authManager.markSyncError(
                mapped.message,
                expectedGeneration = expectedGen,
                silent = silentErrors,
                errorDetail = mapped
            )
            Result.failure(err)
        }
    }

    private suspend fun replayPendingMutations(
        initialToken: String,
        startGen: Long,
        allowRefreshRetry: Boolean
    ): Pair<Int, List<String>> {
        val pending = libraryRepository.getPendingMutations()
            .filter { it.type != PendingSyncMutationEntity.TYPE_CLOUD_HISTORY_PROGRESS }
        if (pending.isEmpty()) return 0 to emptyList()
        var replayed = 0
        val warnings = mutableListOf<String>()
        for (mutation in pending) {
            if (startGen != authManager.currentSessionGeneration()) {
                return replayed to warnings
            }
            val activeTok = activeTokenOrNull() ?: initialToken
            try {
                executeWithAuthRetry(activeTok, startGen, allowRefreshRetry) { tok ->
                    when (mutation.type) {
                        PendingSyncMutationEntity.TYPE_RATE_VIDEO -> {
                            api.rateVideo(tok, mutation.targetId, mutation.payload.ifBlank { "none" })
                        }
                        PendingSyncMutationEntity.TYPE_SUBSCRIBE -> {
                            val resolved = api.resolveChannelId(tok, mutation.targetId)
                                ?: throw YouTubeApiException(404, "channelNotFound", "Channel could not be matched on YouTube.")
                            val remoteSub = try {
                                api.subscribe(tok, resolved)
                            } catch (dup: YouTubeApiException) {
                                if (dup.reason == "subscriptionDuplicate") {
                                    val subId = runCatching { api.findSubscriptionIdForChannel(tok, resolved) }.getOrNull()
                                    RemoteSubscription(
                                        subscriptionId = subId.orEmpty(),
                                        channelId = resolved,
                                        title = mutation.title.ifBlank { resolved },
                                        thumbnail = mutation.thumbnail
                                    )
                                } else {
                                    throw dup
                                }
                            }
                            if (startGen == authManager.currentSessionGeneration()) {
                                libraryRepository.mergeChannelSubscriptionId(
                                    mutation.targetId,
                                    SubscriptionEntity(
                                        channelId = resolved,
                                        name = remoteSub.title.ifBlank { mutation.title.ifBlank { resolved } },
                                        thumbnail = remoteSub.thumbnail.ifBlank { mutation.thumbnail },
                                        subscribedAt = mutation.createdAt,
                                        source = PlaylistEntity.SOURCE_YOUTUBE,
                                        remoteSubscriptionId = remoteSub.subscriptionId.takeIf { it.isNotBlank() },
                                        isLocal = true,
                                        isRemote = true
                                    )
                                )
                            }
                        }
                        PendingSyncMutationEntity.TYPE_UNSUBSCRIBE -> {
                            val resolved = api.resolveChannelId(tok, mutation.targetId)
                            if (resolved != null) {
                                try {
                                    api.unsubscribe(
                                        accessToken = tok,
                                        subscriptionId = mutation.secondaryId?.takeIf { it.isNotBlank() },
                                        channelId = resolved
                                    )
                                } catch (apiErr: YouTubeApiException) {
                                    if (apiErr.code != 404) throw apiErr
                                }
                            }
                        }
                        PendingSyncMutationEntity.TYPE_ADD_PLAYLIST_ITEM -> {
                            val remotePlId = mutation.secondaryId?.takeIf { it.isNotBlank() } ?: return@executeWithAuthRetry
                            val added = api.addVideoToPlaylist(tok, remotePlId, mutation.targetId)
                            val localPlId = mutation.payload.ifBlank { "yt-$remotePlId" }
                            if (startGen == authManager.currentSessionGeneration()) {
                                libraryRepository.savePlaylistItemRemoteId(localPlId, mutation.targetId, added.playlistItemId)
                            }
                        }
                        PendingSyncMutationEntity.TYPE_REMOVE_PLAYLIST_ITEM -> {
                            val remotePlId = mutation.secondaryId?.takeIf { it.isNotBlank() } ?: return@executeWithAuthRetry
                            try {
                                api.removeVideoFromPlaylist(
                                    accessToken = tok,
                                    playlistId = remotePlId,
                                    videoId = mutation.targetId,
                                    playlistItemId = mutation.payload.takeIf { it.isNotBlank() }
                                )
                            } catch (apiErr: YouTubeApiException) {
                                if (apiErr.code != 404) throw apiErr
                            }
                        }
                    }
                }
                libraryRepository.deletePendingMutation(mutation.key)
                replayed++
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                throw expired
            } catch (err: Exception) {
                val nextAttempts = mutation.attempts + 1
                val isPermissionError = err is YouTubeApiException && err.code == 403
                when {
                    isPermissionError -> {
                        // Keep queued so the user can reconnect/grant scope without losing local edits.
                        warnings.add("Reconnect YouTube access to finish sending queued changes.")
                    }
                    isTransientSyncError(err) && nextAttempts < MAX_MUTATION_ATTEMPTS -> {
                        libraryRepository.enqueuePendingMutation(mutation.copy(attempts = nextAttempts))
                        warnings.add("Some queued changes will retry on the next sync.")
                    }
                    else -> {
                        libraryRepository.deletePendingMutation(mutation.key)
                        warnings.add("A queued YouTube change couldn't be applied and was cleared.")
                    }
                }
            }
        }
        return replayed to warnings.distinct()
    }

    private fun isTransientSyncError(err: Throwable): Boolean = when (err) {
        is YouTubeAuthExpiredException -> false
        is YouTubeApiException -> err.code == 429 || err.code in 500..599
        is IOException -> true
        else -> false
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

        val startGen = authManager.currentSessionGeneration()
        val existingSub = libraryRepository.getSubscription(canonicalOrRaw)
            ?: if (canonicalOrRaw != rawTrimmed) libraryRepository.getSubscription(rawTrimmed) else null
        val token = activeTokenOrNull()

        if (currentlySubscribed) {
            if (token.isNullOrBlank()) {
                if (authManager.state.value.isSignedIn && existingSub?.isRemote == true) {
                    libraryRepository.enqueuePendingMutation(
                        PendingSyncMutationEntity(
                            key = "sub:${existingSub.channelId}",
                            type = PendingSyncMutationEntity.TYPE_UNSUBSCRIBE,
                            targetId = existingSub.channelId,
                            secondaryId = existingSub.remoteSubscriptionId,
                            title = name,
                            thumbnail = thumbnail
                        )
                    )
                    removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub.channelId)
                    return Result.success("Unsubscribed locally · queued to sync")
                }
                removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                return Result.success("Unsubscribed locally")
            }

            return try {
                val resolvedId = executeWithAuthRetry(token, startGen) { activeToken ->
                    val resolved = api.resolveChannelId(activeToken, existingSub?.channelId ?: canonicalOrRaw)
                    if (resolved != null) {
                        try {
                            api.unsubscribe(
                                accessToken = activeToken,
                                subscriptionId = existingSub?.remoteSubscriptionId,
                                channelId = resolved
                            )
                        } catch (apiErr: YouTubeApiException) {
                            if (apiErr.code != 404) throw apiErr
                        }
                    }
                    resolved
                }
                if (resolvedId == null) {
                    removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                    return Result.success("Unsubscribed locally")
                }
                removeSubscriptionRows(resolvedId, canonicalOrRaw, rawTrimmed, existingSub?.channelId)
                Result.success("Unsubscribed on YouTube & device")
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
                Result.failure(expired)
            } catch (err: Exception) {
                if (existingSub?.isRemote == true) {
                    if (isTransientSyncError(err) && startGen == authManager.currentSessionGeneration()) {
                        libraryRepository.enqueuePendingMutation(
                            PendingSyncMutationEntity(
                                key = "sub:${existingSub.channelId}",
                                type = PendingSyncMutationEntity.TYPE_UNSUBSCRIBE,
                                targetId = existingSub.channelId,
                                secondaryId = existingSub.remoteSubscriptionId,
                                title = name,
                                thumbnail = thumbnail
                            )
                        )
                        removeSubscriptionRows(canonicalOrRaw, rawTrimmed, existingSub.channelId)
                        Result.success("Unsubscribed locally · queued to sync")
                    } else {
                        authManager.markSyncError(
                            err.message ?: "Could not unsubscribe on YouTube.",
                            expectedGeneration = startGen
                        )
                        Result.failure(err)
                    }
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
            val outcome = executeWithAuthRetry(token, startGen) { activeToken ->
                val resolvedId = api.resolveChannelId(activeToken, canonicalOrRaw)
                    ?: return@executeWithAuthRetry null
                val remoteSub = try {
                    api.subscribe(activeToken, resolvedId)
                } catch (apiErr: YouTubeApiException) {
                    if (apiErr.reason == "subscriptionDuplicate") {
                        val remoteId = runCatching { api.findSubscriptionIdForChannel(activeToken, resolvedId) }.getOrNull()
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
                resolvedId to remoteSub
            }

            if (outcome == null) {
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

            val (resolvedId, remoteSub) = outcome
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
            val committed = dbCommitMutex.withLock {
                if (startGen != authManager.currentSessionGeneration()) {
                    false
                } else {
                    libraryRepository.mergeChannelSubscriptionId(existingSub?.channelId ?: canonicalOrRaw, syncedEntity)
                    if (rawTrimmed != resolvedId && rawTrimmed != existingSub?.channelId) {
                        libraryRepository.deleteSubscription(rawTrimmed)
                    }
                    true
                }
            }
            if (!committed) {
                return Result.failure(IllegalStateException("Signed out while subscription sync was in progress."))
            }
            Result.success("Subscribed on YouTube & device")
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            if (startGen == authManager.currentSessionGeneration()) {
                saveLocalSubscriptionFallback(canonicalOrRaw, rawTrimmed, cleanName, thumbnail, existingSub, now)
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
            }
            Result.failure(expired)
        } catch (err: Exception) {
            if (startGen == authManager.currentSessionGeneration()) {
                saveLocalSubscriptionFallback(canonicalOrRaw, rawTrimmed, cleanName, thumbnail, existingSub, now)
                if (isTransientSyncError(err)) {
                    val targetChannelId = existingSub?.channelId ?: canonicalOrRaw
                    libraryRepository.enqueuePendingMutation(
                        PendingSyncMutationEntity(
                            key = "sub:$targetChannelId",
                            type = PendingSyncMutationEntity.TYPE_SUBSCRIBE,
                            targetId = targetChannelId,
                            title = cleanName,
                            thumbnail = thumbnail
                        )
                    )
                    return Result.success("Subscribed locally · queued to sync")
                }
                authManager.markSyncError(
                    err.message ?: "Could not sync subscription.",
                    expectedGeneration = startGen
                )
            }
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
            remoteSubscriptionId = existingSub?.remoteSubscriptionId,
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
        val startGen = authManager.currentSessionGeneration()
        val token = if (syncToYouTube) activeTokenOrNull() else null
        if (!syncToYouTube || token.isNullOrBlank()) {
            val localId = libraryRepository.createPlaylist(cleanName)
                ?: return Result.failure(IllegalStateException("Could not save local playlist."))
            return Result.success(localId)
        }
        return try {
            val created = executeWithAuthRetry(token, startGen) { activeToken ->
                api.createPlaylist(activeToken, cleanName, isPrivate = isPrivate)
            }
            val id = dbCommitMutex.withLock {
                if (startGen != authManager.currentSessionGeneration()) {
                    throw IllegalStateException("Signed out while creating playlist.")
                }
                libraryRepository.upsertSyncedPlaylist(
                    remoteId = created.playlistId,
                    name = created.title,
                    isPrivate = created.isPrivate
                )
            }
            Result.success(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(
                expired.message ?: "Session expired.",
                expired = true,
                expectedGeneration = startGen
            )
            Result.failure(expired)
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun pushLocalPlaylistToYouTube(localPlaylistId: String): Result<String> = syncMutex.withLock {
        val startGen = authManager.currentSessionGeneration()
        val token = activeTokenOrNull()
            ?: return Result.failure(IllegalStateException("Sign in and authorize YouTube access first."))
        val localPlaylist = libraryRepository.getPlaylist(localPlaylistId)
            ?: return Result.failure(IllegalStateException("Playlist no longer exists."))
        if (localPlaylist.source == PlaylistEntity.SOURCE_YOUTUBE && localPlaylist.remoteId != null) {
            return Result.success(localPlaylistId)
        }
        return try {
            val remotePlaylistId = localPlaylist.remoteId?.takeIf { it.isNotBlank() } ?: run {
                val created = executeWithAuthRetry(token, startGen) { activeToken ->
                    api.createPlaylist(activeToken, localPlaylist.name, isPrivate = localPlaylist.isPrivate)
                }
                dbCommitMutex.withLock {
                    if (startGen != authManager.currentSessionGeneration()) {
                        throw IllegalStateException("Signed out while uploading playlist.")
                    }
                    libraryRepository.savePlaylistRemoteId(localPlaylistId, created.playlistId)
                }
                created.playlistId
            }
            val items = libraryRepository.getPlaylistItems(localPlaylistId)
            val remoteItemMap = mutableMapOf<String, String>()
            for (item in items) {
                val existingItemId = item.remoteItemId?.takeIf { it.isNotBlank() }
                if (existingItemId != null) {
                    remoteItemMap[item.videoId] = existingItemId
                } else {
                    val activeTok = activeTokenOrNull() ?: token
                    val added = executeWithAuthRetry(activeTok, startGen) { currentTok ->
                        api.addVideoToPlaylist(currentTok, remotePlaylistId, item.videoId)
                    }
                    dbCommitMutex.withLock {
                        if (startGen != authManager.currentSessionGeneration()) {
                            throw IllegalStateException("Signed out while uploading playlist.")
                        }
                        libraryRepository.savePlaylistItemRemoteId(localPlaylistId, item.videoId, added.playlistItemId)
                    }
                    remoteItemMap[item.videoId] = added.playlistItemId
                }
            }
            val newId = dbCommitMutex.withLock {
                if (startGen != authManager.currentSessionGeneration()) {
                    throw IllegalStateException("Signed out while uploading playlist.")
                }
                libraryRepository.promoteLocalPlaylistToSynced(
                    localPlaylistId = localPlaylistId,
                    remoteId = remotePlaylistId,
                    remoteItemIds = remoteItemMap
                )
            }
            Result.success(newId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(
                expired.message ?: "Session expired.",
                expired = true,
                expectedGeneration = startGen
            )
            Result.failure(expired)
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun deletePlaylistWithSync(playlistId: String): Result<String> {
        val startGen = authManager.currentSessionGeneration()
        val playlist = libraryRepository.getPlaylist(playlistId)
        val remoteId = playlist?.remoteId
        if (playlistId == com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID ||
            remoteId == YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID
        ) {
            return Result.failure(IllegalArgumentException("Liked Videos is managed by YouTube and can't be deleted here."))
        }
        val token = activeTokenOrNull()

        if (remoteId != null && !token.isNullOrBlank()) {
            try {
                executeWithAuthRetry(token, startGen) { activeToken ->
                    api.deletePlaylist(activeToken, remoteId)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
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

    suspend fun updatePlaylistWithSync(
        playlistId: String,
        newName: String,
        isPrivate: Boolean
    ): Result<String> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Playlist name cannot be empty."))
        }
        val startGen = authManager.currentSessionGeneration()
        val playlist = libraryRepository.getPlaylist(playlistId)
            ?: return Result.failure(IllegalStateException("Playlist no longer exists."))
        val remoteId = playlist.remoteId
        if (playlistId == com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID ||
            remoteId == YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID
        ) {
            return Result.failure(IllegalArgumentException("Liked Videos is managed by YouTube and can't be edited here."))
        }
        val token = activeTokenOrNull()

        val syncedAt = if (remoteId != null && !token.isNullOrBlank()) {
            try {
                executeWithAuthRetry(token, startGen) { activeToken ->
                    api.updatePlaylist(activeToken, remoteId, cleanName, isPrivate)
                }
                System.currentTimeMillis()
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
                return Result.failure(expired)
            } catch (err: Exception) {
                return Result.failure(err)
            }
        } else {
            playlist.syncedAt
        }

        libraryRepository.updatePlaylistMetadata(
            playlistId = playlistId,
            name = cleanName,
            isPrivate = isPrivate,
            source = playlist.source,
            remoteId = remoteId,
            syncedAt = syncedAt
        )
        return Result.success(
            if (remoteId != null && !token.isNullOrBlank()) "Updated playlist on YouTube & device"
            else "Updated local playlist"
        )
    }

    suspend fun rateVideoWithSync(
        videoId: String,
        rating: String,
        meta: LocalVideoMetadata? = null
    ): Result<String> {
        val normalized = rating.lowercase(Locale.US)
        val startGen = authManager.currentSessionGeneration()
        val token = activeTokenOrNull()
        if (token.isNullOrBlank()) {
            return if (authManager.state.value.isSignedIn) {
                libraryRepository.enqueuePendingMutation(
                    PendingSyncMutationEntity(
                        key = "rate:$videoId",
                        type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                        targetId = videoId,
                        payload = normalized,
                        title = meta?.title.orEmpty(),
                        channel = meta?.channel.orEmpty(),
                        thumbnail = meta?.thumbnail.orEmpty()
                    )
                )
                if (normalized == "like" || normalized == "none") {
                    libraryRepository.mirrorLikedPlaylistItemLocally(videoId, meta, liked = normalized == "like")
                }
                Result.success(
                    when (normalized) {
                        "like" -> "Liked locally · queued to sync"
                        "dislike" -> "Disliked locally · queued to sync"
                        else -> "Rating removed locally · queued to sync"
                    }
                )
            } else {
                Result.failure(IllegalStateException("Sign in and authorize YouTube access to rate videos."))
            }
        }
        return try {
            executeWithAuthRetry(token, startGen) { activeToken ->
                api.rateVideo(activeToken, videoId, normalized)
            }
            libraryRepository.deletePendingMutation("rate:$videoId")
            if (normalized == "like" || normalized == "none") {
                libraryRepository.mirrorLikedPlaylistItemLocally(videoId, meta, liked = normalized == "like")
            }
            val msg = when (normalized) {
                "like" -> "Liked on YouTube"
                "dislike" -> "Disliked on YouTube"
                else -> "Rating removed on YouTube"
            }
            Result.success(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expired: YouTubeAuthExpiredException) {
            authManager.markSyncError(
                expired.message ?: "Session expired.",
                expired = true,
                expectedGeneration = startGen
            )
            if (authManager.state.value.isSignedIn && startGen == authManager.currentSessionGeneration()) {
                libraryRepository.enqueuePendingMutation(
                    PendingSyncMutationEntity(
                        key = "rate:$videoId",
                        type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                        targetId = videoId,
                        payload = normalized,
                        title = meta?.title.orEmpty(),
                        channel = meta?.channel.orEmpty(),
                        thumbnail = meta?.thumbnail.orEmpty()
                    )
                )
                if (normalized == "like" || normalized == "none") {
                    libraryRepository.mirrorLikedPlaylistItemLocally(videoId, meta, liked = normalized == "like")
                }
                Result.success(
                    when (normalized) {
                        "like" -> "Liked locally · reconnect to sync"
                        "dislike" -> "Disliked locally · reconnect to sync"
                        else -> "Rating removed locally · reconnect to sync"
                    }
                )
            } else {
                Result.failure(expired)
            }
        } catch (err: Exception) {
            if (isTransientSyncError(err) && startGen == authManager.currentSessionGeneration()) {
                libraryRepository.enqueuePendingMutation(
                    PendingSyncMutationEntity(
                        key = "rate:$videoId",
                        type = PendingSyncMutationEntity.TYPE_RATE_VIDEO,
                        targetId = videoId,
                        payload = normalized,
                        title = meta?.title.orEmpty(),
                        channel = meta?.channel.orEmpty(),
                        thumbnail = meta?.thumbnail.orEmpty()
                    )
                )
                if (normalized == "like" || normalized == "none") {
                    libraryRepository.mirrorLikedPlaylistItemLocally(videoId, meta, liked = normalized == "like")
                }
                Result.success(
                    when (normalized) {
                        "like" -> "Liked locally · queued to sync"
                        "dislike" -> "Disliked locally · queued to sync"
                        else -> "Rating removed locally · queued to sync"
                    }
                )
            } else {
                Result.failure(err)
            }
        }
    }

    suspend fun addVideoToPlaylistWithSync(
        playlistId: String,
        videoId: String,
        meta: LocalVideoMetadata?
    ): Result<String> {
        val startGen = authManager.currentSessionGeneration()
        val playlist = libraryRepository.getPlaylist(playlistId)
        val remoteId = playlist?.remoteId
        if (playlistId == com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID ||
            remoteId == YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID
        ) {
            return rateVideoWithSync(videoId, "like", meta = meta)
        }
        val token = activeTokenOrNull()
        var remoteItemId: String? = null
        var remoteSynced = false
        var queuedOffline = false

        if (remoteId != null && token.isNullOrBlank() && authManager.state.value.isSignedIn) {
            libraryRepository.enqueuePendingMutation(
                PendingSyncMutationEntity(
                    key = "pl:$remoteId:$videoId",
                    type = PendingSyncMutationEntity.TYPE_ADD_PLAYLIST_ITEM,
                    targetId = videoId,
                    secondaryId = remoteId,
                    payload = playlistId,
                    title = meta?.title.orEmpty(),
                    channel = meta?.channel.orEmpty(),
                    thumbnail = meta?.thumbnail.orEmpty()
                )
            )
            queuedOffline = true
        } else if (remoteId != null && !token.isNullOrBlank()) {
            try {
                val added = executeWithAuthRetry(token, startGen) { activeToken ->
                    api.addVideoToPlaylist(activeToken, remoteId, videoId)
                }
                remoteItemId = added.playlistItemId
                remoteSynced = true
                libraryRepository.deletePendingMutation("pl:$remoteId:$videoId")
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
                return Result.failure(expired)
            } catch (err: Exception) {
                if (isTransientSyncError(err) && startGen == authManager.currentSessionGeneration()) {
                    libraryRepository.enqueuePendingMutation(
                        PendingSyncMutationEntity(
                            key = "pl:$remoteId:$videoId",
                            type = PendingSyncMutationEntity.TYPE_ADD_PLAYLIST_ITEM,
                            targetId = videoId,
                            secondaryId = remoteId,
                            payload = playlistId,
                            title = meta?.title.orEmpty(),
                            channel = meta?.channel.orEmpty(),
                            thumbnail = meta?.thumbnail.orEmpty()
                        )
                    )
                    queuedOffline = true
                } else {
                    return Result.failure(err)
                }
            }
        }

        libraryRepository.addVideoToPlaylist(
            playlistId = playlistId,
            videoId = videoId,
            meta = meta,
            remoteItemId = remoteItemId
        )
        return Result.success(
            when {
                remoteSynced -> "Added to YouTube playlist"
                queuedOffline -> "Added locally · queued to sync"
                else -> "Added to playlist"
            }
        )
    }

    suspend fun removeVideoFromPlaylistWithSync(
        playlistId: String,
        videoId: String
    ): Result<String> {
        val startGen = authManager.currentSessionGeneration()
        val playlist = libraryRepository.getPlaylist(playlistId)
        val item = libraryRepository.getPlaylistItem(playlistId, videoId)
        val remoteId = playlist?.remoteId
        if (playlistId == com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID ||
            remoteId == YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID
        ) {
            return rateVideoWithSync(videoId, "none")
        }
        val token = activeTokenOrNull()
        var remoteSynced = false
        var queuedOffline = false

        if (remoteId != null && token.isNullOrBlank() && authManager.state.value.isSignedIn) {
            libraryRepository.enqueuePendingMutation(
                PendingSyncMutationEntity(
                    key = "pl:$remoteId:$videoId",
                    type = PendingSyncMutationEntity.TYPE_REMOVE_PLAYLIST_ITEM,
                    targetId = videoId,
                    secondaryId = remoteId,
                    payload = item?.remoteItemId.orEmpty()
                )
            )
            queuedOffline = true
        } else if (remoteId != null && !token.isNullOrBlank()) {
            try {
                executeWithAuthRetry(token, startGen) { activeToken ->
                    api.removeVideoFromPlaylist(
                        accessToken = activeToken,
                        playlistId = remoteId,
                        videoId = videoId,
                        playlistItemId = item?.remoteItemId
                    )
                }
                remoteSynced = true
                libraryRepository.deletePendingMutation("pl:$remoteId:$videoId")
            } catch (ce: CancellationException) {
                throw ce
            } catch (expired: YouTubeAuthExpiredException) {
                authManager.markSyncError(
                    expired.message ?: "Session expired.",
                    expired = true,
                    expectedGeneration = startGen
                )
                return Result.failure(expired)
            } catch (apiErr: YouTubeApiException) {
                if (apiErr.code != 404) {
                    if (isTransientSyncError(apiErr) && startGen == authManager.currentSessionGeneration()) {
                        libraryRepository.enqueuePendingMutation(
                            PendingSyncMutationEntity(
                                key = "pl:$remoteId:$videoId",
                                type = PendingSyncMutationEntity.TYPE_REMOVE_PLAYLIST_ITEM,
                                targetId = videoId,
                                secondaryId = remoteId,
                                payload = item?.remoteItemId.orEmpty()
                            )
                        )
                        queuedOffline = true
                    } else {
                        return Result.failure(apiErr)
                    }
                }
            } catch (err: Exception) {
                if (isTransientSyncError(err) && startGen == authManager.currentSessionGeneration()) {
                    libraryRepository.enqueuePendingMutation(
                        PendingSyncMutationEntity(
                            key = "pl:$remoteId:$videoId",
                            type = PendingSyncMutationEntity.TYPE_REMOVE_PLAYLIST_ITEM,
                            targetId = videoId,
                            secondaryId = remoteId,
                            payload = item?.remoteItemId.orEmpty()
                        )
                    )
                    queuedOffline = true
                } else {
                    return Result.failure(err)
                }
            }
        }

        libraryRepository.removeVideoFromPlaylist(playlistId, videoId)
        return Result.success(
            when {
                remoteSynced -> "Removed from YouTube playlist"
                queuedOffline -> "Removed locally · queued to sync"
                else -> "Removed from playlist"
            }
        )
    }

    suspend fun signOutAndClearRemoteCache(
        clearSyncedLikes: Boolean = false,
        clearHistory: Boolean = false,
        clearDislikes: Boolean = false
    ) {
        authManager.signOut()
        dbCommitMutex.withLock {
            libraryRepository.clearRemoteAccountCache(
                clearSyncedLikes = clearSyncedLikes,
                clearHistory = clearHistory,
                clearDislikes = clearDislikes
            )
        }
    }

    suspend fun clearAllCloudAndLocalData(): Result<Unit> {
        val cloudResult = cloudSync?.clearAllCloudDataForUser() ?: Result.success(Unit)
        if (cloudResult.isFailure) {
            return cloudResult
        }
        signOutAndClearRemoteCache()
        return Result.success(Unit)
    }

    companion object {
        private const val MAX_MUTATION_ATTEMPTS = 5
        private const val LIKED_VIDEOS_PAGE_CAP_ITEMS = 500
    }
}
