package com.hamp.vid.data.cloud

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.hamp.vid.BuildConfig
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

import java.io.IOException

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

/**
 * Typed Firestore failure carrying a safe user-facing message separately from
 * the structured diagnostic payload so raw JSON never leaks into UI copy.
 */
class FirestoreFailureException(
    val userMessage: String,
    val errorCode: String,
    val operation: OperationType,
    val path: String?,
    val technicalJson: String,
    cause: Throwable? = null
) : IOException(userMessage, cause)

fun mapFirestoreFriendlyMessage(
    exception: Throwable,
    operationType: OperationType
): String {
    val fsCode = (exception as? FirebaseFirestoreException)?.code
    return when (fsCode) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Your account doesn’t have permission to sync this data right now."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "Your cloud backup session expired. Sign in again to continue syncing."
        FirebaseFirestoreException.Code.UNAVAILABLE ->
            "Couldn’t reach Cloud Backup right now. Your local library is still safe."
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "Cloud sync timed out. Try again when your connection is steady."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Cloud sync hit a temporary limit. Please try again in a moment."
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "That synced item is no longer available in Cloud Backup."
        else -> when (operationType) {
            OperationType.DELETE -> "Couldn’t delete this item from Cloud Backup right now."
            OperationType.LIST, OperationType.GET -> "Couldn’t refresh Cloud Backup right now."
            else -> "Couldn’t save changes to Cloud Backup right now."
        }
    }
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?,
    auth: FirebaseAuth? = runCatching { Firebase.auth }.getOrNull()
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError::class.java.simpleName)
        put("operationType", operationType.value)
        put("path", path)
        if (BuildConfig.DEBUG) {
            val currentUser = auth?.currentUser
            val providerInfoList = currentUser?.providerData?.map { provider ->
                JSONObject().apply {
                    put("providerId", provider.providerId)
                    put("email", provider.email)
                }
            } ?: emptyList()

            val authInfoJson = JSONObject().apply {
                put("userId", currentUser?.uid)
                put("email", currentUser?.email)
                put("emailVerified", currentUser?.isEmailVerified)
                put("tenantId", currentUser?.tenantId)
                put("providerInfo", JSONArray(providerInfoList))
            }
            put("authInfo", authInfoJson)
        } else {
            put("signedIn", auth?.currentUser != null)
        }
    }

    val jsonString = errorInfoJson.toString()
    if (BuildConfig.DEBUG) {
        Log.e("FirestoreError", "Firestore Error: $jsonString")
    } else {
        val code = (rootError as? FirebaseFirestoreException)?.code?.name ?: rootError::class.java.simpleName
        Log.e("FirestoreError", "Firestore ${operationType.value} failed ($code) at ${path ?: "unknown"}")
    }
    return mapFirestoreFriendlyMessage(rootError, operationType)
}

fun handleFirestoreErrorAsException(
    exception: Throwable,
    operationType: OperationType,
    path: String?,
    auth: FirebaseAuth? = runCatching { Firebase.auth }.getOrNull()
): FirestoreFailureException {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception
    val friendlyMessage = handleFirestoreError(exception, operationType, path, auth)
    val errorCode = (rootError as? FirebaseFirestoreException)?.code?.name
        ?: rootError::class.java.simpleName.uppercase()
    val techJson = JSONObject().apply {
        put("error", rootError.message ?: rootError::class.java.simpleName)
        put("code", errorCode)
        put("operationType", operationType.value)
        put("path", path)
        if (BuildConfig.DEBUG) {
            auth?.currentUser?.let { currentUser ->
                put("userId", currentUser.uid)
                put("email", currentUser.email)
            }
        }
    }.toString(2)
    return FirestoreFailureException(
        userMessage = friendlyMessage,
        errorCode = errorCode,
        operation = operationType,
        path = path,
        technicalJson = techJson,
        cause = rootError
    )
}
