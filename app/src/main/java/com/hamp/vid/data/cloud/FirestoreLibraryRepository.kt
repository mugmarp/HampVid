package com.hamp.vid.data.cloud

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import com.hamp.vid.R
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistEntity
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.db.SubscriptionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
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
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
                        "saved" to false,
                        "watchProgress" to safeProgress,
                        "lastWatchedAtMs" to safeTimestampMs,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(docRef, payload)
                } else {
                    val updatePayload = mapOf(
                        "title" to title.take(240),
                        "channel" to channel.take(160),
                        "thumbnail" to thumbnail.take(512),
                        "watchProgress" to safeProgress,
                        "lastWatchedAtMs" to safeTimestampMs,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
                    val updatePayload = mapOf(
                        "title" to title.ifBlank { existingTitle }.take(240),
                        "channel" to channel.ifBlank { existingChannel }.take(160),
                        "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                        "liked" to liked,
                        "likedAtMs" to if (liked) safeTimestampMs else 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
                    val updatePayload = mapOf(
                        "title" to title.ifBlank { existingTitle }.take(240),
                        "channel" to channel.ifBlank { existingChannel }.take(160),
                        "thumbnail" to thumbnail.ifBlank { existingThumb }.take(512),
                        "disliked" to disliked,
                        "dislikedAtMs" to if (disliked) safeTimestampMs else 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.update(docRef, updatePayload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.DELETE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.WRITE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.DELETE, docPath, auth)
            Result.failure(e)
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
            handleFirestoreError(e, OperationType.DELETE, currentPath, auth)
            Result.failure(e)
        }
    }

    suspend fun pushLocalSnapshotToCloud(
        history: List<HistoryEntity>,
        likedIds: Set<String>,
        savedIds: Set<String>,
        playlists: List<PlaylistModel>,
        subscriptions: List<SubscriptionEntity>,
        catalog: Map<String, LocalVideoMetadata>,
        dislikedIds: Set<String> = emptySet()
    ): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val historyById = history.associateBy { it.videoId }
        val orderedRecentHistoryIds = history.sortedByDescending { it.lastWatchedAt }.map { it.videoId }
        val allVideoIds = (likedIds + dislikedIds + savedIds + orderedRecentHistoryIds)
            .filter { it.isNotBlank() }
            .distinct()
        for (vid in allVideoIds) {
            val docId = FirestoreDocIds.safeDocId(vid)
            val hist = historyById[vid]
            val meta = catalog[vid]
            val title = hist?.title?.ifBlank { meta?.title.orEmpty() } ?: meta?.title.orEmpty()
            val channel = hist?.channel?.ifBlank { meta?.channel.orEmpty() } ?: meta?.channel.orEmpty()
            val thumbnail = hist?.thumbnail?.ifBlank { meta?.thumbnail.orEmpty() } ?: meta?.thumbnail.orEmpty()
            val liked = vid in likedIds
            val disliked = vid in dislikedIds
            val saved = vid in savedIds
            val progress = hist?.progress?.coerceIn(0f, 1f)?.toDouble() ?: 0.0
            val watchedMs = hist?.lastWatchedAt?.coerceAtLeast(0L) ?: 0L
            val docRef = db.collection("users").document(uid).collection("libraryItems").document(docId)
            try {
                db.runTransaction { tx ->
                    val existing = tx.get(docRef)
                    if (!existing.exists()) {
                        val nowMs = System.currentTimeMillis()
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
                            "likedAtMs" to if (liked) nowMs else null,
                            "dislikedAtMs" to if (disliked) nowMs else null,
                            "savedAtMs" to if (saved) nowMs else null,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ).filterValues { it != null }
                        tx.set(docRef, createPayload)
                    } else {
                        val existingLiked = existing.getBoolean("liked") ?: false
                        val existingDisliked = existing.getBoolean("disliked") ?: false
                        val existingSaved = existing.getBoolean("saved") ?: false
                        val existingWatchedMs = existing.getLong("lastWatchedAtMs") ?: 0L
                        val mergedLiked = existingLiked || liked
                        val mergedDisliked = existingDisliked || disliked
                        val mergedSaved = existingSaved || saved
                        val useLocalProgress = watchedMs > existingWatchedMs
                        if (
                            mergedLiked != existingLiked ||
                            mergedDisliked != existingDisliked ||
                            mergedSaved != existingSaved ||
                            useLocalProgress
                        ) {
                            val nowMs = System.currentTimeMillis()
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
                                updatePayload["liked"] = true
                                updatePayload["likedAtMs"] = nowMs
                            }
                            if (mergedDisliked != existingDisliked) {
                                updatePayload["disliked"] = true
                                updatePayload["dislikedAtMs"] = nowMs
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.WRITE, docRef.path, auth)
                return Result.failure(e)
            }
        }

        for (pl in playlists) {
            upsertPlaylist(pl).onFailure { return Result.failure(it) }
        }
        for (sub in subscriptions) {
            upsertSubscription(sub).onFailure { return Result.failure(it) }
        }
        return Result.success(Unit)
    }

    private companion object {
        const val FIRESTORE_BATCH_LIMIT = 400
    }
}
