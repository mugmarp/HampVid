package com.hamp.vid.data.cloud

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import com.hamp.vid.R
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.db.SubscriptionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await

class FirestoreLibraryRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeUserProfile(userId: String): Flow<CloudUserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user read." }
        val docRef = db.collection("users").document(uid)
        val path = docRef.path
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        CloudUserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeLibraryItems(userId: String): Flow<List<CloudLibraryItem>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user list." }
        val colRef = db.collection("users").document(uid).collection("libraryItems")
        val path = colRef.path
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudLibraryItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observePlaylists(userId: String): Flow<List<CloudPlaylistRecord>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user list." }
        val colRef = db.collection("users").document(uid).collection("playlists")
        val path = colRef.path
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudPlaylistRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeSubscriptions(userId: String): Flow<List<CloudSubscriptionRecord>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user list." }
        val colRef = db.collection("users").document(uid).collection("subscriptions")
        val path = colRef.path
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudSubscriptionRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    private fun handleFlowError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path, auth)
        }
    }

    suspend fun upsertUserProfile(
        displayName: String,
        email: String?,
        avatarUrl: String?,
        youtubeSyncEnabled: Boolean
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val safeName = displayName.trim().ifBlank { "HampVid User" }.take(120)
            val safeEmail = email?.trim()?.takeIf { it.isNotEmpty() }?.take(160)
            val safeAvatar = avatarUrl?.trim()?.takeIf { it.isNotEmpty() }?.take(512)
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path

            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val createPayload = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "displayName" to safeName,
                        "email" to safeEmail,
                        "avatarUrl" to safeAvatar,
                        "youtubeSyncEnabled" to youtubeSyncEnabled,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.set(docRef, createPayload)
                } else {
                    val updatePayload = mutableMapOf<String, Any>(
                        "displayName" to safeName,
                        "email" to (safeEmail ?: FieldValue.delete()),
                        "avatarUrl" to (safeAvatar ?: FieldValue.delete()),
                        "youtubeSyncEnabled" to youtubeSyncEnabled,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun upsertLibraryItemProgress(
        videoId: String,
        title: String,
        channel: String,
        thumbnail: String,
        progress: Float,
        lastWatchedAtMs: Long
    ): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(videoId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/libraryItems/$docId"
        return try {
            val uid = requireUserId()
            require(videoId.isNotBlank()) { "videoId cannot be blank" }
            val safeProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f).toDouble() else 0.0
            val safeTimestampMs = lastWatchedAtMs.coerceAtLeast(0L)
            val docRef = db.collection("users").document(uid).collection("libraryItems").document(docId)
            docPath = docRef.path

            val existing = docRef.get().await()
            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "videoId" to docId,
                    "title" to title.take(240),
                    "channel" to channel.take(160),
                    "thumbnail" to thumbnail.take(512),
                    "liked" to false,
                    "disliked" to false,
                    "saved" to false,
                    "watchProgress" to safeProgress,
                    "lastWatchedAtMs" to safeTimestampMs,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val existingWatchedMs = existing.getLong("lastWatchedAtMs") ?: 0L
                if (safeTimestampMs < existingWatchedMs) {
                    return Result.success(Unit)
                }
                val existingTitle = existing.getString("title").orEmpty()
                val existingChannel = existing.getString("channel").orEmpty()
                val existingThumb = existing.getString("thumbnail").orEmpty()
                val updatePayload = mapOf(
                    "title" to title.ifBlank { existingTitle }.take(240),
                    "channel" to channel.ifBlank { existingChannel }.take(160),
                    "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                    "watchProgress" to safeProgress,
                    "lastWatchedAtMs" to safeTimestampMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(updatePayload, SetOptions.mergeFields(HISTORY_PROGRESS_MERGE_FIELDS)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun setVideoLiked(
        videoId: String,
        title: String,
        channel: String,
        thumbnail: String,
        liked: Boolean,
        likedAtMs: Long
    ): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(videoId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/libraryItems/$docId"
        return try {
            val uid = requireUserId()
            require(videoId.isNotBlank()) { "videoId cannot be blank" }
            val safeTimestampMs = likedAtMs.coerceAtLeast(0L)
            val docRef = db.collection("users").document(uid).collection("libraryItems").document(docId)
            docPath = docRef.path

            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val payload = mapOf(
                        "userId" to uid,
                        "videoId" to docId,
                        "title" to title.take(240),
                        "channel" to channel.take(160),
                        "thumbnail" to thumbnail.take(512),
                        "liked" to liked,
                        "disliked" to false,
                        "saved" to false,
                        "watchProgress" to 0.0,
                        "lastWatchedAtMs" to 0L,
                        "likedAtMs" to if (liked) safeTimestampMs else 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(docRef, payload)
                } else {
                    val existingTitle = existing.getString("title").orEmpty()
                    val existingChannel = existing.getString("channel").orEmpty()
                    val existingThumb = existing.getString("thumbnail").orEmpty()
                    val updatePayload = mutableMapOf<String, Any>(
                        "title" to title.ifBlank { existingTitle }.take(240),
                        "channel" to channel.ifBlank { existingChannel }.take(160),
                        "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                        "liked" to liked,
                        "likedAtMs" to if (liked) safeTimestampMs else 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (liked) {
                        updatePayload["disliked"] = false
                        updatePayload["dislikedAtMs"] = 0L
                    }
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun setVideoDisliked(
        videoId: String,
        title: String = "",
        channel: String = "",
        thumbnail: String = "",
        disliked: Boolean,
        dislikedAtMs: Long
    ): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(videoId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/libraryItems/$docId"
        return try {
            val uid = requireUserId()
            require(videoId.isNotBlank()) { "videoId cannot be blank" }
            val safeTimestampMs = dislikedAtMs.coerceAtLeast(0L)
            val docRef = db.collection("users").document(uid).collection("libraryItems").document(docId)
            docPath = docRef.path

            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val payload = mapOf(
                        "userId" to uid,
                        "videoId" to docId,
                        "title" to title.take(240),
                        "channel" to channel.take(160),
                        "thumbnail" to thumbnail.take(512),
                        "liked" to false,
                        "disliked" to disliked,
                        "saved" to false,
                        "watchProgress" to 0.0,
                        "lastWatchedAtMs" to 0L,
                        "dislikedAtMs" to if (disliked) safeTimestampMs else 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(docRef, payload)
                } else {
                    val existingTitle = existing.getString("title").orEmpty()
                    val existingChannel = existing.getString("channel").orEmpty()
                    val existingThumb = existing.getString("thumbnail").orEmpty()
                    val updatePayload = mutableMapOf<String, Any>(
                        "title" to title.ifBlank { existingTitle }.take(240),
                        "channel" to channel.ifBlank { existingChannel }.take(160),
                        "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                        "disliked" to disliked,
                        "dislikedAtMs" to if (disliked) safeTimestampMs else 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (disliked) {
                        updatePayload["liked"] = false
                        updatePayload["likedAtMs"] = 0L
                    }
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun setVideoSaved(
        videoId: String,
        title: String,
        channel: String,
        thumbnail: String,
        saved: Boolean,
        savedAtMs: Long
    ): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(videoId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/libraryItems/$docId"
        return try {
            val uid = requireUserId()
            require(videoId.isNotBlank()) { "videoId cannot be blank" }
            val safeTimestampMs = savedAtMs.coerceAtLeast(0L)
            val docRef = db.collection("users").document(uid).collection("libraryItems").document(docId)
            docPath = docRef.path

            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val payload = mapOf(
                        "userId" to uid,
                        "videoId" to docId,
                        "title" to title.take(240),
                        "channel" to channel.take(160),
                        "thumbnail" to thumbnail.take(512),
                        "liked" to false,
                        "disliked" to false,
                        "saved" to saved,
                        "watchProgress" to 0.0,
                        "lastWatchedAtMs" to 0L,
                        "savedAtMs" to if (saved) safeTimestampMs else 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(docRef, payload)
                } else {
                    val existingTitle = existing.getString("title").orEmpty()
                    val existingChannel = existing.getString("channel").orEmpty()
                    val existingThumb = existing.getString("thumbnail").orEmpty()
                    val updatePayload = mapOf(
                        "title" to title.ifBlank { existingTitle }.take(240),
                        "channel" to channel.ifBlank { existingChannel }.take(160),
                        "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                        "saved" to saved,
                        "savedAtMs" to if (saved) safeTimestampMs else 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun upsertPlaylist(playlist: PlaylistModel): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(playlist.id)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/playlists/$docId"
        return try {
            val uid = requireUserId()
            val cleanName = playlist.name.trim().take(120)
            require(cleanName.isNotEmpty()) { "Playlist name cannot be empty" }
            val safeSource = if (playlist.source == PlaylistEntity.SOURCE_YOUTUBE) {
                PlaylistEntity.SOURCE_YOUTUBE
            } else {
                PlaylistEntity.SOURCE_LOCAL
            }
            val safeRemoteId = playlist.remoteId?.trim()?.takeIf { it.isNotEmpty() }?.take(128)
            val safeVideoIds = playlist.videoIds
                .map { it.trim().take(64) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(200)

            val docRef = db.collection("users").document(uid).collection("playlists").document(docId)
            docPath = docRef.path
            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val createPayload = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "name" to cleanName,
                        "privateOnly" to playlist.isPrivate,
                        "source" to safeSource,
                        "remoteId" to safeRemoteId,
                        "videoIds" to safeVideoIds,
                        "createdAtMs" to playlist.createdAt.coerceAtLeast(0L),
                        "syncedAtMs" to playlist.syncedAt?.coerceAtLeast(0L),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.set(docRef, createPayload)
                } else {
                    val updatePayload = mutableMapOf<String, Any?>(
                        "name" to cleanName,
                        "privateOnly" to playlist.isPrivate,
                        "source" to safeSource,
                        "remoteId" to safeRemoteId,
                        "videoIds" to safeVideoIds,
                        "syncedAtMs" to playlist.syncedAt?.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun deletePlaylist(playlistId: String): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(playlistId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/playlists/$docId"
        return try {
            val uid = requireUserId()
            require(playlistId.isNotBlank()) { "playlistId cannot be blank" }
            val docRef = db.collection("users").document(uid).collection("playlists").document(docId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.DELETE, docPath, auth))
        }
    }

    suspend fun upsertSubscription(sub: SubscriptionEntity): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(sub.channelId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/subscriptions/$docId"
        return try {
            val uid = requireUserId()
            val safeChannelId = sub.channelId.trim().take(160)
            require(safeChannelId.isNotEmpty()) { "channelId cannot be empty" }
            val safeName = sub.name.trim().ifBlank { safeChannelId }.take(160)
            val safeSource = if (sub.source == PlaylistEntity.SOURCE_YOUTUBE) {
                PlaylistEntity.SOURCE_YOUTUBE
            } else {
                PlaylistEntity.SOURCE_LOCAL
            }
            val safeRemoteSubId = sub.remoteSubscriptionId?.trim()?.takeIf { it.isNotEmpty() }?.take(160)
            val docRef = db.collection("users").document(uid).collection("subscriptions").document(docId)
            docPath = docRef.path
            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                if (!existing.exists()) {
                    val createPayload = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "channelId" to safeChannelId,
                        "name" to safeName,
                        "thumbnail" to sub.thumbnail.take(512),
                        "source" to safeSource,
                        "remoteSubscriptionId" to safeRemoteSubId,
                        "localFlag" to sub.isLocal,
                        "remoteFlag" to sub.isRemote,
                        "subscribedAtMs" to sub.subscribedAt.coerceAtLeast(0L),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.set(docRef, createPayload)
                } else {
                    val updatePayload = mutableMapOf<String, Any?>(
                        "name" to safeName,
                        "thumbnail" to sub.thumbnail.take(512),
                        "source" to safeSource,
                        "remoteSubscriptionId" to safeRemoteSubId,
                        "localFlag" to sub.isLocal,
                        "remoteFlag" to sub.isRemote,
                        "subscribedAtMs" to sub.subscribedAt.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docPath, auth))
        }
    }

    suspend fun deleteSubscription(channelId: String): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(channelId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/subscriptions/$docId"
        return try {
            val uid = requireUserId()
            require(channelId.isNotBlank()) { "channelId cannot be blank" }
            val docRef = db.collection("users").document(uid).collection("subscriptions").document(docId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.DELETE, docPath, auth))
        }
    }

    suspend fun clearAllCloudDataForUser(): Result<Unit> {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: return Result.success(Unit)
        var currentPath = "users/$uid"
        return try {
            val userDoc = db.collection("users").document(uid)
            val subCollections = listOf("libraryItems", "playlists", "subscriptions")
            for (col in subCollections) {
                currentPath = "users/$uid/$col"
                val snap = userDoc.collection(col).get().await()
                for (chunk in snap.documents.chunked(FIRESTORE_BATCH_LIMIT)) {
                    val batch = db.batch()
                    for (doc in chunk) {
                        batch.delete(doc.reference)
                    }
                    batch.commit().await()
                }
            }
            currentPath = userDoc.path
            userDoc.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.DELETE, currentPath, auth))
        }
    }

    suspend fun pushLocalSnapshotToCloud(
        history: List<HistoryEntity>,
        likedIds: Set<String>,
        savedIds: Set<String>,
        playlists: List<PlaylistModel>,
        subscriptions: List<SubscriptionEntity>,
        catalog: Map<String, LocalVideoMetadata>,
        dislikedIds: Set<String> = emptySet(),
        likedAtById: Map<String, Long> = emptyMap(),
        dislikedAtById: Map<String, Long> = emptyMap()
    ): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val userDoc = db.collection("users").document(uid)
        val libraryCol = userDoc.collection("libraryItems")
        val playlistsCol = userDoc.collection("playlists")
        val subsCol = userDoc.collection("subscriptions")

        // Fetch existing remote snapshots once so unchanged items cost 0 writes/transactions.
        val existingLibById: Map<String, DocumentSnapshot>
        val existingPlsById: Map<String, DocumentSnapshot>
        val existingSubsById: Map<String, DocumentSnapshot>
        try {
            existingLibById = libraryCol.get().await().documents.associateBy { it.id }
            existingPlsById = playlistsCol.get().await().documents.associateBy { it.id }
            existingSubsById = subsCol.get().await().documents.associateBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(handleFirestoreErrorAsException(e, OperationType.LIST, "users/$uid", auth))
        }

        val nowMs = System.currentTimeMillis()
        val historyById = history.associateBy { it.videoId }
        val orderedRecentHistoryIds = history.sortedByDescending { it.lastWatchedAt }.map { it.videoId }
        val allVideoIds = (likedIds + dislikedIds + savedIds + orderedRecentHistoryIds)
            .filter { it.isNotBlank() }
            .distinct()

        val pendingCreates = mutableListOf<Pair<com.google.firebase.firestore.DocumentReference, Map<String, Any>>>()
        val videoIdsToTransact = mutableListOf<String>()

        for (vid in allVideoIds) {
            val docId = FirestoreDocIds.safeDocId(vid)
            val hist = historyById[vid]
            val meta = catalog[vid]
            val title = hist?.title?.ifBlank { meta?.title.orEmpty() } ?: meta?.title.orEmpty()
            val channel = hist?.channel?.ifBlank { meta?.channel.orEmpty() } ?: meta?.channel.orEmpty()
            val thumbnail = hist?.thumbnail?.ifBlank { meta?.thumbnail.orEmpty() } ?: meta?.thumbnail.orEmpty()
            val rawLocalLiked = vid in likedIds
            val rawLocalDisliked = vid in dislikedIds
            val localLikedAt = likedAtById[vid] ?: 0L
            val localDislikedAt = dislikedAtById[vid] ?: 0L
            val (liked, disliked) = resolveLikeDislike(rawLocalLiked, localLikedAt, rawLocalDisliked, localDislikedAt)
            val saved = vid in savedIds
            val progress = hist?.progress?.coerceIn(0f, 1f)?.toDouble() ?: 0.0
            val watchedMs = hist?.lastWatchedAt?.coerceAtLeast(0L) ?: 0L
            val existing = existingLibById[docId]
            val docRef = libraryCol.document(docId)
            if (existing == null) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "videoId" to docId,
                    "title" to title.take(240),
                    "channel" to channel.take(160),
                    "thumbnail" to thumbnail.take(512),
                    "liked" to liked,
                    "disliked" to disliked,
                    "saved" to saved,
                    "watchProgress" to progress,
                    "lastWatchedAtMs" to watchedMs,
                    "likedAtMs" to if (liked) (localLikedAt.takeIf { it > 0L } ?: nowMs) else null,
                    "dislikedAtMs" to if (disliked) (localDislikedAt.takeIf { it > 0L } ?: nowMs) else null,
                    "savedAtMs" to if (saved) nowMs else null,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }.mapValues { it.value as Any }
                pendingCreates.add(docRef to createPayload)
            } else {
                val existingLiked = existing.getBoolean("liked") ?: false
                val existingDisliked = existing.getBoolean("disliked") ?: false
                val existingSaved = existing.getBoolean("saved") ?: false
                val existingLikedAt = existing.getLong("likedAtMs") ?: 0L
                val existingDislikedAt = existing.getLong("dislikedAtMs") ?: 0L
                val existingWatchedMs = existing.getLong("lastWatchedAtMs") ?: 0L
                val (mergedLiked, mergedDisliked) = mergeLikeDislikeFlags(
                    existingLiked, existingLikedAt, existingDisliked, existingDislikedAt,
                    liked, localLikedAt, disliked, localDislikedAt
                )
                val mergedSaved = existingSaved || saved
                val useLocalProgress = watchedMs > existingWatchedMs
                if (
                    mergedLiked != existingLiked ||
                    mergedDisliked != existingDisliked ||
                    mergedSaved != existingSaved ||
                    useLocalProgress
                ) {
                    videoIdsToTransact.add(vid)
                }
            }
        }

        val playlistsToUpdate = mutableListOf<PlaylistModel>()
        for (pl in playlists) {
            val docId = FirestoreDocIds.safeDocId(pl.id)
            val cleanName = pl.name.trim().take(120)
            if (cleanName.isEmpty()) continue
            val safeSource = if (pl.source == PlaylistEntity.SOURCE_YOUTUBE) {
                PlaylistEntity.SOURCE_YOUTUBE
            } else {
                PlaylistEntity.SOURCE_LOCAL
            }
            val safeRemoteId = pl.remoteId?.trim()?.takeIf { it.isNotEmpty() }?.take(128)
            val safeVideoIds = pl.videoIds
                .map { it.trim().take(64) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(200)
            val safeSyncedAt = pl.syncedAt?.coerceAtLeast(0L)
            val existing = existingPlsById[docId]
            if (existing == null) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "name" to cleanName,
                    "privateOnly" to pl.isPrivate,
                    "source" to safeSource,
                    "remoteId" to safeRemoteId,
                    "videoIds" to safeVideoIds,
                    "createdAtMs" to pl.createdAt.coerceAtLeast(0L),
                    "syncedAtMs" to safeSyncedAt,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }.mapValues { it.value as Any }
                pendingCreates.add(playlistsCol.document(docId) to createPayload)
            } else {
                val remoteVideoIds = (existing.get("videoIds") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                val changed = existing.getString("name") != cleanName ||
                    existing.getBoolean("privateOnly") != pl.isPrivate ||
                    existing.getString("source") != safeSource ||
                    existing.getString("remoteId") != safeRemoteId ||
                    remoteVideoIds != safeVideoIds ||
                    existing.getLong("syncedAtMs") != safeSyncedAt
                if (changed) playlistsToUpdate.add(pl)
            }
        }

        val subsToUpdate = mutableListOf<SubscriptionEntity>()
        for (sub in subscriptions) {
            val docId = FirestoreDocIds.safeDocId(sub.channelId)
            val safeChannelId = sub.channelId.trim().take(160)
            if (safeChannelId.isEmpty()) continue
            val safeName = sub.name.trim().ifBlank { safeChannelId }.take(160)
            val safeThumb = sub.thumbnail.take(512)
            val safeSource = if (sub.source == PlaylistEntity.SOURCE_YOUTUBE) {
                PlaylistEntity.SOURCE_YOUTUBE
            } else {
                PlaylistEntity.SOURCE_LOCAL
            }
            val safeRemoteSubId = sub.remoteSubscriptionId?.trim()?.takeIf { it.isNotEmpty() }?.take(160)
            val safeSubAt = sub.subscribedAt.coerceAtLeast(0L)
            val existing = existingSubsById[docId]
            if (existing == null) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "channelId" to safeChannelId,
                    "name" to safeName,
                    "thumbnail" to safeThumb,
                    "source" to safeSource,
                    "remoteSubscriptionId" to safeRemoteSubId,
                    "localFlag" to sub.isLocal,
                    "remoteFlag" to sub.isRemote,
                    "subscribedAtMs" to safeSubAt,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }.mapValues { it.value as Any }
                pendingCreates.add(subsCol.document(docId) to createPayload)
            } else {
                val changed = existing.getString("name") != safeName ||
                    existing.getString("thumbnail") != safeThumb ||
                    existing.getString("source") != safeSource ||
                    existing.getString("remoteSubscriptionId") != safeRemoteSubId ||
                    existing.getBoolean("localFlag") != sub.isLocal ||
                    existing.getBoolean("remoteFlag") != sub.isRemote ||
                    existing.getLong("subscribedAtMs") != safeSubAt
                if (changed) subsToUpdate.add(sub)
            }
        }

        // Batch creates (works with offline queue and avoids per-item round trips).
        for (chunk in pendingCreates.chunked(FIRESTORE_BATCH_LIMIT)) {
            try {
                val batch = db.batch()
                for ((ref, payload) in chunk) {
                    batch.set(ref, payload)
                }
                batch.commit().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, "users/$uid", auth))
            }
        }

        // Run transactions only for existing documents that differ, with bounded concurrency.
        val semaphore = Semaphore(SYNC_CONCURRENCY_LIMIT)
        val updateResults = coroutineScope {
            val libJobs = videoIdsToTransact.map { vid ->
                async {
                    semaphore.withPermit {
                        syncExistingLibraryItem(
                            uid = uid,
                            libraryCol = libraryCol,
                            vid = vid,
                            hist = historyById[vid],
                            meta = catalog[vid],
                            localLikedRaw = vid in likedIds,
                            localDislikedRaw = vid in dislikedIds,
                            localLikedAt = likedAtById[vid] ?: 0L,
                            localDislikedAt = dislikedAtById[vid] ?: 0L,
                            saved = vid in savedIds
                        )
                    }
                }
            }
            val plJobs = playlistsToUpdate.map { pl ->
                async { semaphore.withPermit { upsertPlaylist(pl) } }
            }
            val subJobs = subsToUpdate.map { sub ->
                async { semaphore.withPermit { upsertSubscription(sub) } }
            }
            (libJobs + plJobs + subJobs).awaitAll()
        }
        val firstFailure = updateResults.firstOrNull { it.isFailure }
        return firstFailure ?: Result.success(Unit)
    }

    private suspend fun syncExistingLibraryItem(
        uid: String,
        libraryCol: com.google.firebase.firestore.CollectionReference,
        vid: String,
        hist: HistoryEntity?,
        meta: LocalVideoMetadata?,
        localLikedRaw: Boolean,
        localDislikedRaw: Boolean,
        localLikedAt: Long,
        localDislikedAt: Long,
        saved: Boolean
    ): Result<Unit> {
        val docId = FirestoreDocIds.safeDocId(vid)
        val docRef = libraryCol.document(docId)
        val title = hist?.title?.ifBlank { meta?.title.orEmpty() } ?: meta?.title.orEmpty()
        val channel = hist?.channel?.ifBlank { meta?.channel.orEmpty() } ?: meta?.channel.orEmpty()
        val thumbnail = hist?.thumbnail?.ifBlank { meta?.thumbnail.orEmpty() } ?: meta?.thumbnail.orEmpty()
        val (liked, disliked) = resolveLikeDislike(localLikedRaw, localLikedAt, localDislikedRaw, localDislikedAt)
        val progress = hist?.progress?.coerceIn(0f, 1f)?.toDouble() ?: 0.0
        val watchedMs = hist?.lastWatchedAt?.coerceAtLeast(0L) ?: 0L
        return try {
            db.runTransaction { tx ->
                val existing = tx.get(docRef)
                val nowMs = System.currentTimeMillis()
                if (!existing.exists()) {
                    val createPayload = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "videoId" to docId,
                        "title" to title.take(240),
                        "channel" to channel.take(160),
                        "thumbnail" to thumbnail.take(512),
                        "liked" to liked,
                        "disliked" to disliked,
                        "saved" to saved,
                        "watchProgress" to progress,
                        "lastWatchedAtMs" to watchedMs,
                        "likedAtMs" to if (liked) (localLikedAt.takeIf { it > 0L } ?: nowMs) else null,
                        "dislikedAtMs" to if (disliked) (localDislikedAt.takeIf { it > 0L } ?: nowMs) else null,
                        "savedAtMs" to if (saved) nowMs else null,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    tx.set(docRef, createPayload)
                } else {
                    val existingLiked = existing.getBoolean("liked") ?: false
                    val existingDisliked = existing.getBoolean("disliked") ?: false
                    val existingSaved = existing.getBoolean("saved") ?: false
                    val existingLikedAt = existing.getLong("likedAtMs") ?: 0L
                    val existingDislikedAt = existing.getLong("dislikedAtMs") ?: 0L
                    val existingWatchedMs = existing.getLong("lastWatchedAtMs") ?: 0L
                    val (mergedLiked, mergedDisliked) = mergeLikeDislikeFlags(
                        existingLiked, existingLikedAt, existingDisliked, existingDislikedAt,
                        liked, localLikedAt, disliked, localDislikedAt
                    )
                    val mergedSaved = existingSaved || saved
                    val useLocalProgress = watchedMs > existingWatchedMs
                    if (
                        mergedLiked != existingLiked ||
                        mergedDisliked != existingDisliked ||
                        mergedSaved != existingSaved ||
                        useLocalProgress
                    ) {
                        val existingTitle = existing.getString("title").orEmpty()
                        val existingChannel = existing.getString("channel").orEmpty()
                        val existingThumb = existing.getString("thumbnail").orEmpty()
                        val updatePayload = mutableMapOf<String, Any?>(
                            "title" to title.ifBlank { existingTitle }.take(240),
                            "channel" to channel.ifBlank { existingChannel }.take(160),
                            "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (mergedLiked != existingLiked) {
                            updatePayload["liked"] = mergedLiked
                            updatePayload["likedAtMs"] = if (mergedLiked) {
                                maxOf(existingLikedAt, localLikedAt).takeIf { it > 0L } ?: nowMs
                            } else {
                                0L
                            }
                        }
                        if (mergedDisliked != existingDisliked) {
                            updatePayload["disliked"] = mergedDisliked
                            updatePayload["dislikedAtMs"] = if (mergedDisliked) {
                                maxOf(existingDislikedAt, localDislikedAt).takeIf { it > 0L } ?: nowMs
                            } else {
                                0L
                            }
                        }
                        if (mergedSaved != existingSaved) {
                            updatePayload["saved"] = true
                            updatePayload["savedAtMs"] = nowMs
                        }
                        if (useLocalProgress) {
                            updatePayload["watchProgress"] = progress
                            updatePayload["lastWatchedAtMs"] = watchedMs
                        }
                        tx.update(docRef, updatePayload.filterValues { it != null })
                    }
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(handleFirestoreErrorAsException(e, OperationType.WRITE, docRef.path, auth))
        }
    }

    companion object {
        private const val FIRESTORE_BATCH_LIMIT = 400
        private const val SYNC_CONCURRENCY_LIMIT = 5
        private val HISTORY_PROGRESS_MERGE_FIELDS = listOf(
            "title",
            "channel",
            "thumbnail",
            "watchProgress",
            "lastWatchedAtMs",
            "updatedAt"
        )

        /**
         * Ensures a video is never simultaneously liked and disliked. When both flags are set,
         * the more recent timestamp wins (likes break ties).
         */
        internal fun resolveLikeDislike(
            liked: Boolean,
            likedAtMs: Long,
            disliked: Boolean,
            dislikedAtMs: Long
        ): Pair<Boolean, Boolean> {
            if (!liked || !disliked) return liked to disliked
            return if (dislikedAtMs > likedAtMs) false to true else true to false
        }

        internal fun mergeLikeDislikeFlags(
            existingLiked: Boolean,
            existingLikedAtMs: Long,
            existingDisliked: Boolean,
            existingDislikedAtMs: Long,
            localLiked: Boolean,
            localLikedAtMs: Long,
            localDisliked: Boolean,
            localDislikedAtMs: Long
        ): Pair<Boolean, Boolean> {
            val candidateLiked = existingLiked || localLiked
            val candidateLikedAt = when {
                existingLiked && localLiked -> maxOf(existingLikedAtMs, localLikedAtMs)
                localLiked -> localLikedAtMs
                else -> existingLikedAtMs
            }
            val candidateDisliked = existingDisliked || localDisliked
            val candidateDislikedAt = when {
                existingDisliked && localDisliked -> maxOf(existingDislikedAtMs, localDislikedAtMs)
                localDisliked -> localDislikedAtMs
                else -> existingDislikedAtMs
            }
            return resolveLikeDislike(
                candidateLiked,
                candidateLikedAt,
                candidateDisliked,
                candidateDislikedAt
            )
        }
    }
}
