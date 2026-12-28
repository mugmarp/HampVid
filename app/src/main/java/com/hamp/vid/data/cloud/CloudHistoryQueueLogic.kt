package com.hamp.vid.data.cloud

import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Pure policy helpers for coalesced offline cloud history progress mutations
 * and account-switch merge gating.
 */
object CloudHistoryQueueLogic {
    const val KEY_PREFIX = "cloud_hist:"
    const val BASE_BACKOFF_MS = 2_000L
    const val MAX_BACKOFF_MS = 5L * 60_000L
    const val MAX_RETRY_ATTEMPTS = 8

    fun mutationKey(uid: String, videoId: String): String = "$KEY_PREFIX${uid.trim()}:$videoId"

    /**
     * Exponential backoff: 2s, 4s, 8s, 16s, 32s, 64s, 128s, 256s, capped at 5 minutes.
     */
    fun computeBackoffDelayMs(attempts: Int): Long {
        val shift = attempts.coerceIn(0, 8)
        val raw = BASE_BACKOFF_MS * (1L shl shift)
        return raw.coerceAtMost(MAX_BACKOFF_MS)
    }

    /**
     * Returns true when a failed cloud history write is worth retrying later
     * (network outages, timeouts, throttling, unavailable service).
     */
    fun isRetryableError(error: Throwable?): Boolean {
        if (error == null) return true
        val causeChain = generateSequence(error) { it.cause }.toList()
        if (causeChain.any { it is IllegalArgumentException || it is IllegalStateException }) {
            return false
        }
        val fsCode = causeChain
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
            ?.code
        return when (fsCode) {
            FirebaseFirestoreException.Code.INVALID_ARGUMENT,
            FirebaseFirestoreException.Code.FAILED_PRECONDITION,
            FirebaseFirestoreException.Code.UNIMPLEMENTED,
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            FirebaseFirestoreException.Code.UNAUTHENTICATED -> false
            else -> true
        }
    }

    /**
     * Returns true when signing into [currentUid] after [lastSyncedUid] should pause
     * automatic cloud upload and ask the user whether to merge existing local data.
     */
    fun shouldPromptBeforeCloudMerge(
        lastSyncedUid: String?,
        currentUid: String,
        hasLocalPersonalData: Boolean
    ): Boolean {
        val prev = lastSyncedUid?.takeIf { it.isNotBlank() } ?: return false
        if (currentUid.isBlank() || prev == currentUid) return false
        return hasLocalPersonalData
    }
}

data class AccountMergePrompt(
    val previousUid: String,
    val newUid: String,
    val historyCount: Int,
    val likedCount: Int,
    val dislikedCount: Int,
    val savedCount: Int
)
