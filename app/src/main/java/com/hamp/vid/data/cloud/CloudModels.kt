package com.hamp.vid.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.security.MessageDigest

sealed interface CloudSyncUiState<out T> {
    data object Loading : CloudSyncUiState<Nothing>
    data class Success<T>(val data: T) : CloudSyncUiState<T>
    data class Error(val message: String) : CloudSyncUiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val avatarUrl: String? = null,
    val youtubeSyncEnabled: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudLibraryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val videoId: String = "",
    val title: String = "",
    val channel: String = "",
    val thumbnail: String = "",
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val saved: Boolean = false,
    val watchProgress: Double = 0.0,
    val lastWatchedAtMs: Long = 0L,
    val likedAtMs: Long? = null,
    val dislikedAtMs: Long? = null,
    val savedAtMs: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPlaylistRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val privateOnly: Boolean = true,
    val source: String = "local",
    val remoteId: String? = null,
    val videoIds: List<String> = emptyList(),
    val createdAtMs: Long = 0L,
    val syncedAtMs: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudSubscriptionRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val channelId: String = "",
    val name: String = "",
    val thumbnail: String = "",
    val source: String = "local",
    val remoteSubscriptionId: String? = null,
    val localFlag: Boolean = true,
    val remoteFlag: Boolean = false,
    val subscribedAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

internal object FirestoreDocIds {
    private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")

    fun safeDocId(rawId: String): String {
        val trimmed = rawId.trim()
        if (trimmed.length in 1..128 && VALID_ID_REGEX.matches(trimmed)) {
            return trimmed
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(trimmed.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "doc_$hex"
    }
}
