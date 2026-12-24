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

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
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
    return jsonString
}
