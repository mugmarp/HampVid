package com.hamp.vid.data.account

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.activity.result.IntentSenderRequest
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.hamp.vid.R
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class GoogleAuthState(
    val isSignedIn: Boolean = false,
    val firebaseUid: String? = null,
    val email: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val hasYouTubeScope: Boolean = false,
    val isAuthorizing: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAt: Long? = null,
    val statusMessage: String? = null,
    val nonBlockingNotice: String? = null,
    val errorMessage: String? = null,
    val errorDetail: UserFacingError? = null
) {
    val isCloudSynced: Boolean get() = !firebaseUid.isNullOrBlank()
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

class GoogleAuthManager(
    context: Context,
    private val api: YouTubeAccountApi,
    private val firebaseAuthOverride: FirebaseAuth? = null
) {
    private val appContext = context.applicationContext
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val firebaseAuth: FirebaseAuth?
        get() = firebaseAuthOverride ?: if (FirebaseApp.getApps(appContext).isNotEmpty()) Firebase.auth else null

    @Volatile
    private var accessToken: String? = null
    @Volatile
    private var tokenAcquiredAtMs: Long = 0L
    @Volatile
    private var isTestSession: Boolean = false
    @Volatile
    private var lastStartupRefreshAttemptMs: Long = 0L

    private val sessionGeneration = AtomicLong(0L)
    private val sessionLock = Any()
    private val tokenRefreshMutex = Mutex()
    private val startupRefreshMutex = Mutex()

    private val _state = MutableStateFlow(initialInMemoryState())
    val state: StateFlow<GoogleAuthState> = _state.asStateFlow()

    private val _cloudSessionActive = MutableStateFlow(firebaseAuth?.currentUser != null)
    val cloudSessionActive: StateFlow<Boolean> = _cloudSessionActive.asStateFlow()

    private val _cloudMergeGateOpenForUid = MutableStateFlow<String?>(null)
    val cloudMergeGateOpenForUid: StateFlow<String?> = _cloudMergeGateOpenForUid.asStateFlow()

    fun setCloudMergeGateOpenForUid(uid: String?) {
        _cloudMergeGateOpenForUid.value = uid?.takeIf { it.isNotBlank() }
    }

    fun isCloudMergeGateOpenFor(uid: String?): Boolean =
        !uid.isNullOrBlank() && _cloudMergeGateOpenForUid.value == uid

    fun currentSessionGeneration(): Long = sessionGeneration.get()

    fun currentFirebaseUid(): String? = firebaseAuth?.currentUser?.uid

    fun getLastSyncedUid(): String? =
        prefs.getString(KEY_LAST_SYNCED_UID, null)?.takeIf { it.isNotBlank() }

    fun setLastSyncedUid(uid: String) {
        val clean = uid.trim()
        if (clean.isEmpty()) return
        prefs.edit { putString(KEY_LAST_SYNCED_UID, clean) }
    }

    fun clearLastSyncedUid() {
        prefs.edit { remove(KEY_LAST_SYNCED_UID) }
    }

    private fun initialInMemoryState(): GoogleAuthState {
        val fbUser = firebaseAuth?.currentUser
        return if (fbUser != null) {
            GoogleAuthState(
                isSignedIn = true,
                firebaseUid = fbUser.uid,
                email = fbUser.email,
                displayName = fbUser.displayName,
                avatarUrl = fbUser.photoUrl?.toString(),
                hasYouTubeScope = false
            )
        } else {
            GoogleAuthState()
        }
    }

    suspend fun hydratePersistedState() {
        withContext(Dispatchers.IO) {
            val persisted = loadPersistedState()
            synchronized(sessionLock) {
                if (sessionGeneration.get() != 0L) return@synchronized
                val cur = _state.value
                when {
                    !cur.isSignedIn && persisted.isSignedIn -> {
                        _state.value = persisted
                    }
                    cur.isSignedIn -> {
                        _state.value = cur.copy(
                            email = cur.email ?: persisted.email,
                            displayName = cur.displayName ?: persisted.displayName,
                            avatarUrl = cur.avatarUrl ?: persisted.avatarUrl,
                            lastSyncedAt = cur.lastSyncedAt ?: persisted.lastSyncedAt
                        )
                    }
                }
            }
        }
    }

    private fun loadPersistedState(): GoogleAuthState {
        val fbAuth = firebaseAuth
        val fbUser = fbAuth?.currentUser
        val signedIn = if (fbAuth != null) {
            if (fbUser == null && prefs.getBoolean(KEY_SIGNED_IN, false)) {
                persistProfile(signedIn = false, email = null, displayName = null, avatarUrl = null, lastSyncedAt = null)
            }
            fbUser != null
        } else {
            prefs.getBoolean(KEY_SIGNED_IN, false)
        }
        return GoogleAuthState(
            isSignedIn = signedIn,
            firebaseUid = fbUser?.uid,
            email = if (signedIn) fbUser?.email ?: prefs.getString(KEY_EMAIL, null) else null,
            displayName = if (signedIn) fbUser?.displayName ?: prefs.getString(KEY_DISPLAY_NAME, null) else null,
            avatarUrl = if (signedIn) fbUser?.photoUrl?.toString() ?: prefs.getString(KEY_AVATAR_URL, null) else null,
            hasYouTubeScope = false,
            lastSyncedAt = if (signedIn) prefs.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L } else null
        )
    }

    private fun persistProfile(
        signedIn: Boolean,
        email: String?,
        displayName: String?,
        avatarUrl: String?,
        lastSyncedAt: Long? = _state.value.lastSyncedAt
    ) {
        prefs.edit {
            putBoolean(KEY_SIGNED_IN, signedIn)
            if (email != null) putString(KEY_EMAIL, email) else remove(KEY_EMAIL)
            if (displayName != null) putString(KEY_DISPLAY_NAME, displayName) else remove(KEY_DISPLAY_NAME)
            if (avatarUrl != null) putString(KEY_AVATAR_URL, avatarUrl) else remove(KEY_AVATAR_URL)
            if (lastSyncedAt != null) putLong(KEY_LAST_SYNCED_AT, lastSyncedAt) else remove(KEY_LAST_SYNCED_AT)
        }
    }

    fun currentAccessToken(): String? = synchronized(sessionLock) {
        val tok = accessToken?.takeIf { it.isNotBlank() } ?: return null
        if (!isTestSession && System.currentTimeMillis() - tokenAcquiredAtMs >= TOKEN_SOFT_TTL_MS) {
            return null
        }
        tok
    }

    @VisibleForTesting
    internal fun setSessionForTesting(token: String?, signedIn: Boolean = !token.isNullOrBlank()) {
        synchronized(sessionLock) {
            sessionGeneration.incrementAndGet()
            accessToken = token
            tokenAcquiredAtMs = System.currentTimeMillis()
            isTestSession = !token.isNullOrBlank()
            _state.update {
                it.copy(
                    isSignedIn = signedIn,
                    hasYouTubeScope = !token.isNullOrBlank(),
                    errorMessage = null,
                    errorDetail = null
                )
            }
        }
    }

    fun markSyncing(syncing: Boolean, statusMessage: String? = null, expectedGeneration: Long? = null) {
        synchronized(sessionLock) {
            if (expectedGeneration != null && expectedGeneration != sessionGeneration.get()) return
            _state.update {
                it.copy(
                    isSyncing = syncing,
                    statusMessage = statusMessage ?: it.statusMessage,
                    errorMessage = if (syncing) null else it.errorMessage,
                    errorDetail = if (syncing) null else it.errorDetail
                )
            }
        }
    }

    fun markSyncSuccess(message: String, expectedGeneration: Long? = null) {
        synchronized(sessionLock) {
            if (expectedGeneration != null && expectedGeneration != sessionGeneration.get()) return
            val now = System.currentTimeMillis()
            persistProfile(
                signedIn = _state.value.isSignedIn,
                email = _state.value.email,
                displayName = _state.value.displayName,
                avatarUrl = _state.value.avatarUrl,
                lastSyncedAt = now
            )
            _state.update {
                it.copy(
                    isSyncing = false,
                    lastSyncedAt = now,
                    statusMessage = message,
                    nonBlockingNotice = null,
                    errorMessage = null,
                    errorDetail = null
                )
            }
        }
    }

    fun markSyncError(
        message: String,
        expired: Boolean = false,
        expectedGeneration: Long? = null,
        silent: Boolean = false,
        errorDetail: UserFacingError? = null
    ) {
        synchronized(sessionLock) {
            if (expectedGeneration != null && expectedGeneration != sessionGeneration.get()) return
            if (expired) {
                accessToken = null
                tokenAcquiredAtMs = 0L
            }
            _state.update {
                it.copy(
                    isSyncing = false,
                    hasYouTubeScope = if (expired) false else it.hasYouTubeScope,
                    errorMessage = if (silent) it.errorMessage else message,
                    errorDetail = if (silent) it.errorDetail else errorDetail
                )
            }
        }
    }

    fun clearMessages() {
        _state.update { it.copy(statusMessage = null, nonBlockingNotice = null, errorMessage = null, errorDetail = null) }
    }

    fun dismissNotice() {
        _state.update { it.copy(nonBlockingNotice = null) }
    }

    fun cancelAuthorizationInFlight() {
        _state.update { it.copy(isAuthorizing = false) }
    }

    suspend fun attemptAutoSignIn(context: Context): Boolean {
        hydratePersistedState()
        val existingUser = firebaseAuth?.currentUser
        if (existingUser != null) {
            _cloudSessionActive.value = true
            _state.update {
                it.copy(
                    isSignedIn = true,
                    firebaseUid = existingUser.uid,
                    email = existingUser.email ?: it.email,
                    displayName = existingUser.displayName ?: it.displayName,
                    avatarUrl = existingUser.photoUrl?.toString() ?: it.avatarUrl
                )
            }
            return true
        }
        val activity = context.findActivity() ?: return false
        val clientId = runCatching { appContext.getString(R.string.default_web_client_id) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: return false

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        return try {
            val response = CredentialManager.create(activity).getCredential(activity, request)
            val cred = response.credential
            if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val fbUser = firebaseAuth?.signInWithCredential(
                    GoogleAuthProvider.getCredential(googleCred.idToken, null)
                )?.await()?.user
                val email = fbUser?.email ?: googleCred.id
                val name = fbUser?.displayName ?: googleCred.displayName ?: googleCred.givenName ?: email
                val avatar = fbUser?.photoUrl?.toString() ?: googleCred.profilePictureUri?.toString()
                persistProfile(signedIn = true, email = email, displayName = name, avatarUrl = avatar)
                _cloudSessionActive.value = fbUser != null
                if (_cloudMergeGateOpenForUid.value != fbUser?.uid) {
                    _cloudMergeGateOpenForUid.value = null
                }
                _state.update {
                    it.copy(
                        isSignedIn = true,
                        firebaseUid = fbUser?.uid,
                        email = email,
                        displayName = name,
                        avatarUrl = avatar,
                        errorMessage = null,
                        errorDetail = null
                    )
                }
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun signInAndAuthorize(
        activity: Activity,
        onResolutionNeeded: (IntentSenderRequest) -> Unit,
        onLegacySignInNeeded: ((Intent) -> Unit)? = null
    ): Boolean {
        _state.update {
            it.copy(
                isAuthorizing = true,
                errorMessage = null,
                errorDetail = null,
                nonBlockingNotice = null,
                statusMessage = null
            )
        }
        val hostActivity = activity.findActivity() ?: run {
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = "Unable to launch Google Sign-In without an Activity context."
                )
            }
            return false
        }
        val gmsStatus = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(hostActivity)
        }.getOrDefault(ConnectionResult.SUCCESS)
        if (gmsStatus in setOf(
                ConnectionResult.SERVICE_MISSING,
                ConnectionResult.SERVICE_DISABLED,
                ConnectionResult.SERVICE_INVALID
            )
        ) {
            val gmsLabel = GoogleApiAvailability.getInstance().getErrorString(gmsStatus)
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = "Google Play Services is unavailable on this device ($gmsLabel). Anonymous local mode remains active."
                )
            }
            return false
        }
        val clientId = try {
            appContext.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = "Google Sign-In configuration missing: default_web_client_id not found."
                )
            }
            return false
        }

        val credentialManager = CredentialManager.create(hostActivity)
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId)
            .setNonce(generateNonce())
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        val credStartMs = android.os.SystemClock.elapsedRealtime()
        try {
            val response = credentialManager.getCredential(
                context = hostActivity,
                request = request
            )
            val cred = response.credential
            if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                completeFirebaseSignInWithIdToken(
                    idToken = googleCred.idToken,
                    fallbackEmail = googleCred.id,
                    fallbackName = googleCred.displayName ?: googleCred.givenName,
                    fallbackAvatar = googleCred.profilePictureUri?.toString()
                )
            } else {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = "Unsupported credential type returned."
                    )
                }
                return false
            }
        } catch (err: GetCredentialCancellationException) {
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - credStartMs
            Log.w("Auth", "Google Sign-In flow cancelled/dismissed in ${elapsedMs}ms: ${err.message}", err)
            if (shouldFallbackOnCredentialCancel(elapsedMs, err.message) &&
                launchLegacyGoogleSignIn(hostActivity, clientId, onLegacySignInNeeded)
            ) {
                return false
            }
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = null,
                    errorDetail = null,
                    statusMessage = "Google Sign-In was cancelled. Anonymous local mode remains active."
                )
            }
            return false
        } catch (err: NoCredentialException) {
            Log.w("Auth", "CredentialManager returned NoCredentialException, attempting Play Services fallback", err)
            if (launchLegacyGoogleSignIn(hostActivity, clientId, onLegacySignInNeeded)) {
                return false
            }
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = "No Google account found on this device. Add one in Android Settings or keep using local mode."
                )
            }
            return false
        } catch (err: GetCredentialProviderConfigurationException) {
            Log.w("Auth", "CredentialManager provider unavailable, attempting Play Services fallback", err)
            if (launchLegacyGoogleSignIn(hostActivity, clientId, onLegacySignInNeeded)) {
                return false
            }
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = formatProviderUnavailableMessage(gmsStatus, err)
                )
            }
            return false
        } catch (err: GetCredentialUnsupportedException) {
            Log.w("Auth", "CredentialManager unsupported on device, attempting Play Services fallback", err)
            if (launchLegacyGoogleSignIn(hostActivity, clientId, onLegacySignInNeeded)) {
                return false
            }
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = formatProviderUnavailableMessage(gmsStatus, err)
                )
            }
            return false
        } catch (err: GetCredentialException) {
            Log.w("Auth", "CredentialManager failed (${err::class.simpleName}), attempting Play Services fallback", err)
            if (launchLegacyGoogleSignIn(hostActivity, clientId, onLegacySignInNeeded)) {
                return false
            }
            val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = err.errorMessage?.toString()
                        ?: err.message
                        ?: formatProviderUnavailableMessage(gmsStatus, err),
                    errorDetail = mapped
                )
            }
            return false
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            Log.e("Auth", "Google Sign-In failed", err)
            val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = mapped.message,
                    errorDetail = mapped
                )
            }
            return false
        }

        return authorizeYouTubeScopes(hostActivity, onResolutionNeeded)
    }

    @Suppress("DEPRECATION")
    suspend fun handleLegacyGoogleSignInResult(
        activity: Activity?,
        resultCode: Int,
        data: Intent?,
        onResolutionNeeded: (IntentSenderRequest) -> Unit
    ): Boolean {
        if (resultCode == Activity.RESULT_CANCELED && data == null) {
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = null,
                    errorDetail = null,
                    statusMessage = "Google Sign-In was cancelled. Anonymous local mode remains active."
                )
            }
            return false
        }
        val hostActivity = activity.findActivity()
        return try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            val account = task.getResult(ApiException::class.java)
            val idToken = account?.idToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Google Sign-In did not return an ID token for Firebase.")
            completeFirebaseSignInWithIdToken(
                idToken = idToken,
                fallbackEmail = account.email,
                fallbackName = account.displayName ?: account.givenName,
                fallbackAvatar = account.photoUrl?.toString()
            )
            if (hostActivity != null) {
                authorizeYouTubeScopes(hostActivity, onResolutionNeeded)
            } else {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        nonBlockingNotice = if (it.isCloudSynced) {
                            "Cloud Backup is active. Reopen Profile to optionally connect YouTube Sync."
                        } else {
                            null
                        }
                    )
                }
                false
            }
        } catch (err: ApiException) {
            if (err.statusCode == GoogleSignInStatusCodes.SIGN_IN_CANCELLED || err.statusCode == 16) {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = null,
                        errorDetail = null,
                        statusMessage = "Google Sign-In was cancelled. Anonymous local mode remains active."
                    )
                }
                return false
            }
            val message = when (err.statusCode) {
                GoogleSignInStatusCodes.SIGN_IN_FAILED ->
                    "Google Sign-In failed on this device (code 12500). Ensure a Google account is active and SHA-1 matches Firebase."
                GoogleSignInStatusCodes.SIGN_IN_CURRENTLY_IN_PROGRESS ->
                    "Google Sign-In is already in progress. Please wait a moment and try again."
                GoogleSignInStatusCodes.NETWORK_ERROR ->
                    "Network error during Google Sign-In. Check your internet connection."
                GoogleSignInStatusCodes.DEVELOPER_ERROR ->
                    "Google Sign-In configuration mismatch (code 10). Check app signing SHA-1 in Firebase Console."
                GoogleSignInStatusCodes.SERVICE_VERSION_UPDATE_REQUIRED ->
                    "Google Play Services requires an update on this device for Google Sign-In."
                else ->
                    "Google Sign-In failed on this device (code ${err.statusCode})."
            }
            val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
            _state.update { it.copy(isAuthorizing = false, errorMessage = message, errorDetail = mapped.copy(message = message)) }
            false
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
            _state.update {
                it.copy(
                    isAuthorizing = false,
                    errorMessage = mapped.message,
                    errorDetail = mapped
                )
            }
            false
        }
    }

    private suspend fun completeFirebaseSignInWithIdToken(
        idToken: String,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?
    ) {
        val fbAuth = firebaseAuth
        val fbUser = fbAuth?.signInWithCredential(
            GoogleAuthProvider.getCredential(idToken, null)
        )?.await()?.user
        if (fbAuth != null && fbUser == null) {
            throw IllegalStateException("Firebase sign-in did not return an active user.")
        }
        val email = fbUser?.email ?: fallbackEmail
        val name = fbUser?.displayName ?: fallbackName ?: email
        val avatar = fbUser?.photoUrl?.toString() ?: fallbackAvatar
        persistProfile(signedIn = true, email = email, displayName = name, avatarUrl = avatar)
        lastStartupRefreshAttemptMs = 0L
        _cloudSessionActive.value = fbUser != null
        if (_cloudMergeGateOpenForUid.value != fbUser?.uid) {
            _cloudMergeGateOpenForUid.value = null
        }
        _state.update {
            it.copy(
                isSignedIn = true,
                firebaseUid = fbUser?.uid,
                email = email,
                displayName = name,
                avatarUrl = avatar,
                statusMessage = if (email != null) "Signed in as $email. Cloud sync active." else "Signed in. Cloud sync active.",
                errorMessage = null,
                errorDetail = null
            )
        }
    }

    internal fun shouldFallbackOnCredentialCancel(elapsedMs: Long, message: String?): Boolean {
        val msg = message?.lowercase().orEmpty()
        if (elapsedMs < 1_000L && !msg.contains("user")) return true
        return msg.contains("blocked") ||
            msg.contains("reauth") ||
            msg.contains("caller") ||
            msg.contains("unavailable") ||
            msg.contains("failed") ||
            msg.contains("error") ||
            msg.contains("no credential") ||
            msg.contains("no account") ||
            msg.contains("missing") ||
            msg.contains("internal") ||
            msg.contains("timeout")
    }

    @Suppress("DEPRECATION")
    private fun launchLegacyGoogleSignIn(
        activity: Activity,
        clientId: String,
        onLegacySignInNeeded: ((Intent) -> Unit)?
    ): Boolean {
        if (onLegacySignInNeeded == null) return false
        return runCatching {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(clientId)
                .requestEmail()
                .requestProfile()
                .build()
            val signInIntent = GoogleSignIn.getClient(activity, gso).signInIntent
            onLegacySignInNeeded(signInIntent)
            true
        }.getOrElse { err ->
            Log.w("Auth", "Failed to build legacy GoogleSignIn intent", err)
            false
        }
    }

    private fun formatProviderUnavailableMessage(gmsStatus: Int, err: GetCredentialException): String {
        return if (gmsStatus != ConnectionResult.SUCCESS) {
            val gmsLabel = GoogleApiAvailability.getInstance().getErrorString(gmsStatus)
            "Google Play Services on this device cannot handle Sign-In ($gmsLabel). Update Google Play Services or continue in local mode."
        } else {
            err.errorMessage?.toString()
                ?: err.message
                ?: "No Google credential provider is active on this device."
        }
    }

    suspend fun authorizeYouTubeScopes(
        activity: Activity,
        onResolutionNeeded: (IntentSenderRequest) -> Unit
    ): Boolean {
        _state.update { it.copy(isAuthorizing = true, errorMessage = null, errorDetail = null, nonBlockingNotice = null) }
        return try {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(YOUTUBE_SCOPES)
                .build()
            val result = Identity.getAuthorizationClient(activity)
                .authorize(authRequest)
                .awaitResult()
            val pending = result.pendingIntent
            if (result.hasResolution() && pending != null) {
                onResolutionNeeded(IntentSenderRequest.Builder(pending.intentSender).build())
                false
            } else {
                completeAuthorization(result.accessToken, result.grantedScopes)
            }
        } catch (err: ApiException) {
            val cloudActive = _state.value.isCloudSynced || _cloudSessionActive.value
            if (cloudActive) {
                val accountHint = _state.value.email ?: "your Google account"
                val notice = if (err.statusCode == 16) {
                    "Cloud Backup is active. YouTube Sync was cancelled or blocked (add $accountHint to OAuth Test Users if in Testing mode)."
                } else {
                    "Cloud Backup is active, but YouTube Sync is unavailable on this device."
                }
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = null,
                        errorDetail = null,
                        nonBlockingNotice = notice
                    )
                }
            } else {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
                val msg = "YouTube OAuth authorization failed (code ${err.statusCode}). Ensure Google Play Services and OAuth client configuration are active for this device."
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = msg,
                        errorDetail = mapped.copy(message = msg)
                    )
                }
            }
            false
        } catch (err: Exception) {
            val cloudActive = _state.value.isCloudSynced || _cloudSessionActive.value
            if (cloudActive) {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = null,
                        errorDetail = null,
                        nonBlockingNotice = "Cloud Backup is active, but YouTube Sync is unavailable on this device."
                    )
                }
            } else {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = mapped.message,
                        errorDetail = mapped
                    )
                }
            }
            false
        }
    }

    suspend fun handleAuthorizationIntentResult(
        data: Intent?,
        resultCode: Int = Activity.RESULT_OK
    ): Boolean {
        if (resultCode == Activity.RESULT_CANCELED && data == null) {
            val cloudActive = _state.value.isCloudSynced || _cloudSessionActive.value
            if (cloudActive) {
                val accountHint = _state.value.email ?: "your Google account"
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = null,
                        errorDetail = null,
                        nonBlockingNotice = "Cloud Backup is active. YouTube Sync was cancelled or blocked (add $accountHint to OAuth Test Users if in Testing mode)."
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = "YouTube permission prompt was cancelled.",
                        errorDetail = null
                    )
                }
            }
            return false
        }
        return try {
            val result = Identity.getAuthorizationClient(appContext)
                .getAuthorizationResultFromIntent(data)
            completeAuthorization(result.accessToken, result.grantedScopes)
        } catch (err: ApiException) {
            val cloudActive = _state.value.isCloudSynced || _cloudSessionActive.value
            if (cloudActive) {
                val accountHint = _state.value.email ?: "your Google account"
                val notice = if (err.statusCode == 16) {
                    "Cloud Backup is active. YouTube Sync was cancelled or blocked (add $accountHint to OAuth Test Users if in Testing mode)."
                } else {
                    "Cloud Backup is active, but YouTube Sync could not connect (code ${err.statusCode})."
                }
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = null,
                        errorDetail = null,
                        nonBlockingNotice = notice
                    )
                }
            } else {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
                val msg = if (err.statusCode == 16) {
                    "YouTube permission prompt was cancelled."
                } else {
                    "YouTube permission failed (code ${err.statusCode})."
                }
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = msg,
                        errorDetail = if (err.statusCode == 16) null else mapped.copy(message = msg)
                    )
                }
            }
            false
        } catch (err: Exception) {
            val cloudActive = _state.value.isCloudSynced || _cloudSessionActive.value
            if (cloudActive) {
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = null,
                        errorDetail = null,
                        nonBlockingNotice = "Cloud Backup is active, but YouTube Sync could not connect."
                    )
                }
            } else {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.AUTH)
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        errorMessage = mapped.message,
                        errorDetail = mapped
                    )
                }
            }
            false
        }
    }

    suspend fun ensureSilentSessionOnStartup(force: Boolean = false): Boolean = startupRefreshMutex.withLock {
        hydratePersistedState()
        if (!_state.value.isSignedIn) return false
        if (currentAccessToken() != null) return true
        val now = System.currentTimeMillis()
        if (!force && lastStartupRefreshAttemptMs > 0L && now - lastStartupRefreshAttemptMs < STARTUP_REFRESH_COOLDOWN_MS) {
            return false
        }
        lastStartupRefreshAttemptMs = now
        !tryRefreshSilentAccessToken(timeoutMs = STARTUP_REFRESH_TIMEOUT_MS).isNullOrBlank()
    }

    suspend fun refreshAccessTokenOnExpiry(failedToken: String?): String? {
        val shouldRefresh = synchronized(sessionLock) {
            if (isTestSession || !_state.value.isSignedIn) return@synchronized false
            if (failedToken == null || accessToken == failedToken) {
                accessToken = null
                tokenAcquiredAtMs = 0L
            }
            true
        }
        if (!shouldRefresh) return null
        return tryRefreshSilentAccessToken()
    }

    suspend fun tryRefreshSilentAccessToken(
        timeoutMs: Long = SILENT_REFRESH_TIMEOUT_MS
    ): String? = tokenRefreshMutex.withLock {
        currentAccessToken()?.let { return it }
        val startGen = synchronized(sessionLock) {
            if (isTestSession || !_state.value.isSignedIn) return null
            sessionGeneration.get()
        }
        return runCatching {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(YOUTUBE_SCOPES)
                .build()
            val result = withTimeoutOrNull(timeoutMs) {
                Identity.getAuthorizationClient(appContext)
                    .authorize(authRequest)
                    .awaitResult()
            } ?: return null
            if (!result.hasResolution() && !result.accessToken.isNullOrBlank()) {
                val granted = result.grantedScopes
                val hasYt = granted.isEmpty() || YOUTUBE_SCOPE in granted
                if (hasYt) {
                    synchronized(sessionLock) {
                        if (sessionGeneration.get() != startGen || !_state.value.isSignedIn) {
                            return null
                        }
                        accessToken = result.accessToken
                        tokenAcquiredAtMs = System.currentTimeMillis()
                        isTestSession = false
                        _state.update { it.copy(hasYouTubeScope = true, errorMessage = null, errorDetail = null) }
                        result.accessToken
                    }
                } else {
                    null
                }
            } else {
                null
            }
        }.getOrNull()
    }

    private suspend fun completeAuthorization(
        token: String?,
        grantedScopes: List<String>
    ): Boolean {
        val cleanToken = token?.takeIf { it.isNotBlank() }
        val hasYouTube = cleanToken != null && (grantedScopes.isEmpty() || YOUTUBE_SCOPE in grantedScopes)
        if (!hasYouTube) {
            synchronized(sessionLock) {
                accessToken = null
                tokenAcquiredAtMs = 0L
                _state.update {
                    it.copy(
                        isAuthorizing = false,
                        hasYouTubeScope = false,
                        errorMessage = "YouTube read/write permission was not granted."
                    )
                }
            }
            return false
        }

        val startGen = sessionGeneration.get()
        val existing = _state.value
        val userInfo = if (existing.email.isNullOrBlank() || existing.displayName.isNullOrBlank()) {
            runCatching { api.fetchUserInfo(cleanToken) }.getOrNull()
        } else {
            null
        }

        return synchronized(sessionLock) {
            if (sessionGeneration.get() != startGen) {
                false
            } else {
                val latest = _state.value
                val finalEmail = userInfo?.email ?: latest.email
                val finalName = userInfo?.name ?: latest.displayName ?: finalEmail ?: "Google Account"
                val finalAvatar = userInfo?.pictureUrl ?: latest.avatarUrl

                accessToken = cleanToken
                tokenAcquiredAtMs = System.currentTimeMillis()
                isTestSession = false
                persistProfile(
                    signedIn = true,
                    email = finalEmail,
                    displayName = finalName,
                    avatarUrl = finalAvatar
                )
                _state.update {
                    it.copy(
                        isSignedIn = true,
                        email = finalEmail,
                        displayName = finalName,
                        avatarUrl = finalAvatar,
                        hasYouTubeScope = true,
                        isAuthorizing = false,
                        statusMessage = "Connected to YouTube sync",
                        nonBlockingNotice = null,
                        errorMessage = null,
                        errorDetail = null
                    )
                }
                true
            }
        }
    }

    suspend fun signOut(onBeforeSignOut: suspend () -> Unit = {}) {
        withContext(NonCancellable) {
            _cloudSessionActive.value = false
            _cloudMergeGateOpenForUid.value = null
            runCatching { onBeforeSignOut() }
            synchronized(sessionLock) {
                sessionGeneration.incrementAndGet()
                accessToken = null
                tokenAcquiredAtMs = 0L
                isTestSession = false
                lastStartupRefreshAttemptMs = 0L
                persistProfile(signedIn = false, email = null, displayName = null, avatarUrl = null, lastSyncedAt = null)
                _state.value = GoogleAuthState(
                    isSignedIn = false,
                    firebaseUid = null,
                    statusMessage = "Signed out. Anonymous local mode is active."
                )
            }
            withTimeoutOrNull(1_500L) {
                try {
                    CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w("Auth", "Failed to clear credential state: ${e.message}")
                }
                clearLegacyGoogleSignIn()
            }
            firebaseAuth?.signOut()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun clearLegacyGoogleSignIn() {
        runCatching {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).build()
            GoogleSignIn.getClient(appContext, gso).signOut().await()
        }
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { res ->
            if (cont.isActive) cont.resume(res)
        }
        addOnFailureListener { err ->
            if (cont.isActive) cont.resumeWithException(err)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }

    private fun generateNonce(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    }

    companion object {
        private const val PREFS_NAME = "hampvid_google_account_prefs"
        private const val KEY_SIGNED_IN = "signed_in"
        private const val KEY_EMAIL = "email"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_AVATAR_URL = "avatar_url"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        private const val KEY_LAST_SYNCED_UID = "last_synced_uid"
        private const val TOKEN_SOFT_TTL_MS = 50L * 60_000L
        private const val SILENT_REFRESH_TIMEOUT_MS = 4_000L
        private const val STARTUP_REFRESH_TIMEOUT_MS = 5_000L
        private const val STARTUP_REFRESH_COOLDOWN_MS = 15_000L

        const val YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube"
        private val YOUTUBE_SCOPES = listOf(
            Scope(YOUTUBE_SCOPE),
            Scope("https://www.googleapis.com/auth/userinfo.profile"),
            Scope("https://www.googleapis.com/auth/userinfo.email")
        )
    }
}
