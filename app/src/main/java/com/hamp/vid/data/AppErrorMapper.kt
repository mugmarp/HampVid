package com.hamp.vid.data

import com.google.firebase.firestore.FirebaseFirestoreException
import com.hamp.vid.BuildConfig
import com.hamp.vid.data.account.YouTubeApiException
import com.hamp.vid.data.account.YouTubeAuthExpiredException
import com.hamp.vid.data.cloud.FirestoreFailureException
import com.hamp.vid.data.download.InvalidResponse
import com.hamp.vid.data.download.NetworkFailure
import com.hamp.vid.data.download.SourceRequired
import com.hamp.vid.data.download.TransferStopped
import com.hamp.vid.data.innertube.InnerTubeCascadeException
import com.hamp.vid.data.innertube.InnerTubeRequestException
import com.hamp.vid.domain.AppErrorRedactor
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.UserFacingError
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Translates raw exceptions and legacy error strings into consistent
 * [UserFacingError] instances with plain-language copy first and optional
 * diagnostic details tucked behind an expandable toggle.
 */
object AppErrorMapper {

    fun from(
        throwable: Throwable,
        context: ErrorContext = ErrorContext.GENERIC,
        isDebug: Boolean = BuildConfig.DEBUG
    ): UserFacingError {
        val causeChain = generateSequence(throwable) { it.cause }.toList()
        val rawDetails = buildRawDetails(causeChain, isDebug)

        // Check specific domain exceptions first (checking wrapped causes too).
        causeChain.filterIsInstance<FirestoreFailureException>().firstOrNull()?.let { fsFailure ->
            return mapFirestoreCode(
                codeName = fsFailure.errorCode,
                fallbackMessage = fsFailure.userMessage,
                rawDetails = AppErrorRedactor.sanitize(fsFailure.technicalJson, redactSensitive = !isDebug),
                context = context
            )
        }

        causeChain.filterIsInstance<FirebaseFirestoreException>().firstOrNull()?.let { fsError ->
            return mapFirestoreCode(
                codeName = fsError.code.name,
                fallbackMessage = null,
                rawDetails = rawDetails,
                context = context
            )
        }

        causeChain.filterIsInstance<InnerTubeCascadeException>().firstOrNull()?.let { cascade ->
            return mapInnerTubeCascade(cascade, rawDetails, context)
        }

        causeChain.filterIsInstance<InnerTubeRequestException>().firstOrNull()?.let { req ->
            return mapHttpStatus(
                code = req.httpStatus,
                rawDetails = rawDetails,
                context = context,
                rawCode = "HTTP ${req.httpStatus}"
            )
        }

        causeChain.filterIsInstance<YouTubeAuthExpiredException>().firstOrNull()?.let {
            return UserFacingError(
                title = "Reconnect your YouTube account",
                message = "Your Google session expired. Sign in again to continue syncing with YouTube.",
                category = ErrorCategory.AUTH,
                rawCode = "AUTH_EXPIRED",
                technicalDetails = rawDetails,
                isRetryable = true,
                actionLabel = "Reconnect"
            )
        }

        causeChain.filterIsInstance<YouTubeApiException>().firstOrNull()?.let { api ->
            val enrichedDetails = buildYouTubeApiDetails(rawDetails, api, isDebug)
            return mapYouTubeApi(api, enrichedDetails, context)
        }

        causeChain.filterIsInstance<TransferStopped>().firstOrNull()?.let {
            return UserFacingError(
                title = "Download paused",
                message = "The transfer was paused or cancelled before finishing.",
                category = ErrorCategory.STORAGE,
                rawCode = "TRANSFER_STOPPED",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<SourceRequired>().firstOrNull()?.let { src ->
            return UserFacingError(
                title = "Download link expired",
                message = "This media link needs to be refreshed before the download can continue.",
                category = ErrorCategory.PLAYBACK,
                rawCode = "HTTP ${src.status}",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<NetworkFailure>().firstOrNull()?.let {
            return UserFacingError(
                title = defaultNetworkTitle(context),
                message = "The connection dropped or timed out. Check your internet and try again.",
                category = ErrorCategory.NETWORK,
                rawCode = "NETWORK_FAILURE",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<InvalidResponse>().firstOrNull()?.let {
            return UserFacingError(
                title = "Unexpected response",
                message = "The server sent data HampVid couldn’t read. Try again in a moment.",
                category = ErrorCategory.NETWORK,
                rawCode = "INVALID_RESPONSE",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.firstOrNull {
            it is UnknownHostException || it is NoRouteToHostException || it is ConnectException
        }?.let { netErr ->
            return UserFacingError(
                title = "No internet connection",
                message = "Check your Wi-Fi or mobile data and try again.",
                category = ErrorCategory.NETWORK,
                rawCode = netErr::class.java.simpleName.uppercase(),
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<SocketTimeoutException>().firstOrNull()?.let {
            return UserFacingError(
                title = "Request timed out",
                message = "The server took too long to respond. Try again in a moment.",
                category = ErrorCategory.NETWORK,
                rawCode = "TIMEOUT",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<SSLException>().firstOrNull()?.let {
            return UserFacingError(
                title = "Secure connection failed",
                message = "Couldn’t establish a secure connection. Check your network or device clock.",
                category = ErrorCategory.NETWORK,
                rawCode = "SSL_ERROR",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }

        causeChain.filterIsInstance<FileNotFoundException>().firstOrNull()?.let {
            return UserFacingError(
                title = "File not found",
                message = "The selected file could not be opened or is no longer available.",
                category = ErrorCategory.STORAGE,
                rawCode = "FILE_NOT_FOUND",
                technicalDetails = rawDetails,
                isRetryable = false
            )
        }

        causeChain.filterIsInstance<SecurityException>().firstOrNull()?.let {
            return UserFacingError(
                title = "Permission needed",
                message = "HampVid doesn’t have permission to complete this action.",
                category = ErrorCategory.PERMISSION,
                rawCode = "PERMISSION_DENIED",
                technicalDetails = rawDetails,
                isRetryable = false
            )
        }

        val message = throwable.message?.trim()
        return fromMessage(
            rawMessage = message,
            context = context,
            isDebug = isDebug,
            extraDetails = rawDetails
        )
    }

    fun fromMessage(
        rawMessage: String?,
        context: ErrorContext = ErrorContext.GENERIC,
        isDebug: Boolean = BuildConfig.DEBUG,
        extraDetails: String? = null
    ): UserFacingError {
        val raw = rawMessage?.trim().orEmpty()
        val extra = extraDetails?.trim().orEmpty()
        val mergedRawDetails = when {
            extra.isNotEmpty() && (raw.isEmpty() || extra.contains(raw)) -> extra
            extra.isNotEmpty() -> "$extra\n$raw"
            else -> raw
        }
        val combinedDetails = AppErrorRedactor.sanitize(
            raw = mergedRawDetails,
            redactSensitive = !isDebug
        ).ifBlank { null }

        // Handle raw JSON error payloads (e.g., legacy Firestore JSON strings).
        if (raw.startsWith("{") && raw.endsWith("}")) {
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            if (parsed != null && (parsed.has("error") || parsed.has("operationType"))) {
                val inner = parsed.optString("error")
                val code = when {
                    inner.contains("PERMISSION_DENIED", ignoreCase = true) -> "PERMISSION_DENIED"
                    inner.contains("UNAUTHENTICATED", ignoreCase = true) -> "UNAUTHENTICATED"
                    inner.contains("UNAVAILABLE", ignoreCase = true) -> "UNAVAILABLE"
                    inner.contains("DEADLINE_EXCEEDED", ignoreCase = true) -> "DEADLINE_EXCEEDED"
                    inner.contains("RESOURCE_EXHAUSTED", ignoreCase = true) -> "RESOURCE_EXHAUSTED"
                    else -> parsed.optString("operationType").uppercase().ifBlank { "CLOUD_ERROR" }
                }
                val prettyJson = runCatching { parsed.toString(2) }.getOrDefault(raw)
                return mapFirestoreCode(
                    codeName = code,
                    fallbackMessage = null,
                    rawDetails = AppErrorRedactor.sanitize(prettyJson, redactSensitive = !isDebug),
                    context = context
                )
            }
        }

        val lower = raw.lowercase()

        if (isVerificationSignal(lower)) {
            return verificationError(combinedDetails, context)
        }

        if (lower.contains("quotaexceeded") || lower.contains("daily quota") || lower.contains("rate limit") || lower.contains("http 429")) {
            return UserFacingError(
                title = "Daily limit reached",
                message = "Too many requests were made right now. Please try again later.",
                category = ErrorCategory.QUOTA,
                rawCode = "QUOTA_EXCEEDED",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("default_web_client_id") || lower.contains("code 10") || lower.contains("oauth client configuration") || lower.contains("developer_error")) {
            return UserFacingError(
                title = "Sign-in isn’t configured",
                message = "Google Sign-In couldn’t start on this build. Please try again later or update the app.",
                category = ErrorCategory.AUTH,
                rawCode = "AUTH_CONFIG_ERROR",
                technicalDetails = combinedDetails,
                isRetryable = false
            )
        }

        if (lower.contains("code 12500") || lower.contains("oauth test users") || lower.contains("testing mode")) {
            return UserFacingError(
                title = "Google Sign-In unavailable",
                message = "Google couldn’t approve this sign-in right now. Check your account access and try again.",
                category = ErrorCategory.AUTH,
                rawCode = "SIGN_IN_FAILED",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("session expired") || lower.contains("re-authorize") || lower.contains("unauthenticated") || lower.contains("insufficientpermissions")) {
            return UserFacingError(
                title = "Reconnect your Google account",
                message = "Sign in again and approve YouTube access to continue.",
                category = ErrorCategory.AUTH,
                rawCode = "AUTH_REQUIRED",
                technicalDetails = combinedDetails,
                isRetryable = true,
                actionLabel = "Reconnect"
            )
        }

        if (lower.contains("age") && (lower.contains("restrict") || lower.contains("verify") || lower.contains("confirm"))) {
            return UserFacingError(
                title = "Age-restricted video",
                message = "YouTube requires age verification for this video, so it can’t be loaded here.",
                category = ErrorCategory.VERIFICATION,
                rawCode = "AGE_RESTRICTED",
                technicalDetails = combinedDetails,
                isRetryable = false
            )
        }

        if (lower.contains("private video") ||
            lower.contains("video is private") ||
            (lower.contains("unavailable") && (context == ErrorContext.VIDEO_DETAILS || context == ErrorContext.DOWNLOAD_FORMATS))
        ) {
            return UserFacingError(
                title = if (context == ErrorContext.DOWNLOAD_FORMATS) "Formats unavailable" else "Video unavailable",
                message = "This video may be private, removed, or restricted in your region.",
                category = ErrorCategory.NOT_FOUND,
                rawCode = "VIDEO_UNAVAILABLE",
                technicalDetails = combinedDetails,
                isRetryable = false
            )
        }

        if (lower.contains("sign-in cancel") || lower.contains("canceled by user") || lower.contains("cancelled by user")) {
            return UserFacingError(
                title = "Sign-in cancelled",
                message = "No changes were made. Tap Sign in whenever you’re ready.",
                category = ErrorCategory.AUTH,
                rawCode = null,
                technicalDetails = null,
                isRetryable = true
            )
        }

        Regex("""\bhttp\s*(\d{3})\b""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { httpCode ->
            if (httpCode in 400..599) {
                return mapHttpStatus(
                    code = httpCode,
                    rawDetails = combinedDetails.orEmpty(),
                    context = context,
                    rawCode = "HTTP $httpCode"
                )
            }
        }

        if (lower.contains("error_code_decoder") || lower.contains("codec") || lower.contains("mediacodec")) {
            return UserFacingError(
                title = "Couldn’t play this format",
                message = "This device had trouble decoding the video stream. Try a lower quality or retry.",
                category = ErrorCategory.PLAYBACK,
                rawCode = "DECODER_ERROR",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("native playback failed") || lower.contains("error_code_io") || lower.contains("error_code_parsing")) {
            return UserFacingError(
                title = "Playback interrupted",
                message = "The video stream couldn’t keep playing. Try retrying the stream or switching quality.",
                category = ErrorCategory.PLAYBACK,
                rawCode = "PLAYBACK_ERROR",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("permission_denied") || lower.contains("missing or insufficient permissions")) {
            return UserFacingError(
                title = "Access denied",
                message = "Your account doesn’t have permission to access this data right now.",
                category = ErrorCategory.PERMISSION,
                rawCode = "PERMISSION_DENIED",
                technicalDetails = combinedDetails,
                isRetryable = false
            )
        }

        if (lower.contains("unknownhost") || lower.contains("unable to resolve host") || lower.contains("offline") || lower.contains("no internet") || lower.contains("network is unreachable")) {
            return UserFacingError(
                title = "No internet connection",
                message = "Check your Wi-Fi or mobile data and try again.",
                category = ErrorCategory.NETWORK,
                rawCode = "NETWORK_OFFLINE",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("timeout") || lower.contains("timed out")) {
            return UserFacingError(
                title = "Request timed out",
                message = "The server took too long to respond. Try again in a moment.",
                category = ErrorCategory.NETWORK,
                rawCode = "TIMEOUT",
                technicalDetails = combinedDetails,
                isRetryable = true
            )
        }

        if (lower.contains("no space left") || lower.contains("enospc") || lower.contains("storage full")) {
            return UserFacingError(
                title = "Not enough storage",
                message = "Free up space on your device and try again.",
                category = ErrorCategory.STORAGE,
                rawCode = "STORAGE_FULL",
                technicalDetails = combinedDetails,
                isRetryable = false
            )
        }

        val (defaultTitle, defaultMessage, defaultCategory) = defaultCopyForContext(context)
        return UserFacingError(
            title = defaultTitle,
            message = defaultMessage,
            category = defaultCategory,
            rawCode = null,
            technicalDetails = combinedDetails,
            isRetryable = true
        )
    }

    private fun mapInnerTubeCascade(
        cascade: InnerTubeCascadeException,
        rawDetails: String,
        context: ErrorContext
    ): UserFacingError {
        val statuses = cascade.attempts.mapNotNull { it.playabilityStatus?.uppercase() }.toSet()
        val combinedMessages = cascade.attempts.joinToString(" ") { it.message.lowercase() }
        val httpCodes = cascade.attempts.mapNotNull { it.httpStatus }

        if (isVerificationSignal(combinedMessages) || "LOGIN_REQUIRED" in statuses) {
            return verificationError(rawDetails, context)
        }
        if ("AGE_CHECK_REQUIRED" in statuses || combinedMessages.contains("age-restricted") || combinedMessages.contains("confirm your age")) {
            return UserFacingError(
                title = "Age-restricted video",
                message = "YouTube requires age verification for this video, so it can’t be loaded here.",
                category = ErrorCategory.VERIFICATION,
                rawCode = "AGE_CHECK_REQUIRED",
                technicalDetails = rawDetails,
                isRetryable = false
            )
        }
        if (httpCodes.any { it == 429 }) {
            return UserFacingError(
                title = "Too many requests",
                message = "YouTube temporarily slowed down requests. Wait a moment and try again.",
                category = ErrorCategory.QUOTA,
                rawCode = "HTTP 429",
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }
        if ("ERROR" in statuses || combinedMessages.contains("private video") || combinedMessages.contains("unavailable")) {
            return UserFacingError(
                title = if (context == ErrorContext.DOWNLOAD_FORMATS) "Formats unavailable" else "Video unavailable",
                message = "This video may be private, removed, or restricted in your region.",
                category = ErrorCategory.NOT_FOUND,
                rawCode = statuses.firstOrNull() ?: "UNAVAILABLE",
                technicalDetails = rawDetails,
                isRetryable = false
            )
        }
        val (title, message, category) = defaultCopyForContext(context)
        return UserFacingError(
            title = title,
            message = message,
            category = category,
            rawCode = statuses.firstOrNull() ?: httpCodes.firstOrNull()?.let { "HTTP $it" } ?: "CLIENT_CASCADE",
            technicalDetails = rawDetails,
            isRetryable = true
        )
    }

    private fun mapYouTubeApi(
        api: YouTubeApiException,
        rawDetails: String,
        context: ErrorContext
    ): UserFacingError = when (api.reason) {
        "insufficientPermissions" -> UserFacingError(
            title = "YouTube permission needed",
            message = "Reconnect your Google account and grant YouTube access to sync.",
            category = ErrorCategory.PERMISSION,
            rawCode = "HTTP ${api.code} · insufficientPermissions",
            technicalDetails = rawDetails,
            isRetryable = true,
            actionLabel = "Authorize"
        )
        "youtubeSignupRequired" -> UserFacingError(
            title = "No YouTube channel found",
            message = "This Google account doesn’t have a YouTube channel yet.",
            category = ErrorCategory.AUTH,
            rawCode = "HTTP ${api.code} · youtubeSignupRequired",
            technicalDetails = rawDetails,
            isRetryable = false
        )
        "quotaExceeded", "dailyLimitExceeded" -> UserFacingError(
            title = "YouTube sync limit reached",
            message = "YouTube’s daily sync quota is full for now. Try syncing again later.",
            category = ErrorCategory.QUOTA,
            rawCode = "HTTP ${api.code} · ${api.reason}",
            technicalDetails = rawDetails,
            isRetryable = true
        )
        "subscriptionDuplicate" -> UserFacingError(
            title = "Already subscribed",
            message = "You’re already subscribed to this channel on YouTube.",
            category = ErrorCategory.SYNC,
            rawCode = "HTTP ${api.code} · subscriptionDuplicate",
            technicalDetails = rawDetails,
            isRetryable = false
        )
        else -> mapHttpStatus(
            code = api.code,
            rawDetails = rawDetails,
            context = context,
            rawCode = listOfNotNull("HTTP ${api.code}", api.reason?.takeIf { it.isNotBlank() }).joinToString(" · ")
        )
    }

    private fun mapFirestoreCode(
        codeName: String,
        fallbackMessage: String?,
        rawDetails: String?,
        context: ErrorContext
    ): UserFacingError = when (codeName.uppercase()) {
        "PERMISSION_DENIED" -> UserFacingError(
            title = "Cloud access denied",
            message = "Your account doesn’t have permission to sync this data right now.",
            category = ErrorCategory.PERMISSION,
            rawCode = "PERMISSION_DENIED",
            technicalDetails = rawDetails,
            isRetryable = false
        )
        "UNAUTHENTICATED" -> UserFacingError(
            title = "Sign in to sync",
            message = "Your cloud backup session expired. Sign in again to resume syncing.",
            category = ErrorCategory.AUTH,
            rawCode = "UNAUTHENTICATED",
            technicalDetails = rawDetails,
            isRetryable = true,
            actionLabel = "Sign in"
        )
        "UNAVAILABLE" -> UserFacingError(
            title = "Cloud backup unreachable",
            message = "Couldn’t reach Cloud Backup right now. Your local changes are still safe on this device.",
            category = ErrorCategory.NETWORK,
            rawCode = "UNAVAILABLE",
            technicalDetails = rawDetails,
            isRetryable = true
        )
        "DEADLINE_EXCEEDED" -> UserFacingError(
            title = "Cloud sync timed out",
            message = "Syncing took too long to complete. Try again when your connection is steady.",
            category = ErrorCategory.NETWORK,
            rawCode = "DEADLINE_EXCEEDED",
            technicalDetails = rawDetails,
            isRetryable = true
        )
        "RESOURCE_EXHAUSTED" -> UserFacingError(
            title = "Cloud limit reached",
            message = "Too many cloud sync requests were made. Please wait a bit and try again.",
            category = ErrorCategory.QUOTA,
            rawCode = "RESOURCE_EXHAUSTED",
            technicalDetails = rawDetails,
            isRetryable = true
        )
        "NOT_FOUND" -> UserFacingError(
            title = "Cloud item not found",
            message = "That synced item no longer exists in your backup.",
            category = ErrorCategory.NOT_FOUND,
            rawCode = "NOT_FOUND",
            technicalDetails = rawDetails,
            isRetryable = false
        )
        else -> {
            val (title, defaultMsg, cat) = defaultCopyForContext(
                if (context == ErrorContext.GENERIC) ErrorContext.CLOUD_SYNC else context
            )
            UserFacingError(
                title = title,
                message = fallbackMessage?.takeIf { it.isNotBlank() && !it.startsWith("{") } ?: defaultMsg,
                category = cat,
                rawCode = codeName.ifBlank { "CLOUD_ERROR" },
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }
    }

    private fun mapHttpStatus(
        code: Int,
        rawDetails: String,
        context: ErrorContext,
        rawCode: String
    ): UserFacingError = when {
        code == 401 -> UserFacingError(
            title = "Reconnect your account",
            message = "Your session expired. Sign in again to continue.",
            category = ErrorCategory.AUTH,
            rawCode = rawCode,
            technicalDetails = rawDetails,
            isRetryable = true
        )
        code == 403 -> UserFacingError(
            title = "Request blocked",
            message = "The server refused this request right now. Try again later.",
            category = ErrorCategory.PERMISSION,
            rawCode = rawCode,
            technicalDetails = rawDetails,
            isRetryable = true
        )
        code == 404 -> UserFacingError(
            title = "Content not found",
            message = "This item is no longer available or may have been removed.",
            category = ErrorCategory.NOT_FOUND,
            rawCode = rawCode,
            technicalDetails = rawDetails,
            isRetryable = false
        )
        code == 429 -> UserFacingError(
            title = "Too many requests",
            message = "Please wait a moment and try again.",
            category = ErrorCategory.QUOTA,
            rawCode = rawCode,
            technicalDetails = rawDetails,
            isRetryable = true
        )
        code in 500..599 -> UserFacingError(
            title = "Service temporarily unavailable",
            message = "The server is having trouble right now. Please try again shortly.",
            category = ErrorCategory.NETWORK,
            rawCode = rawCode,
            technicalDetails = rawDetails,
            isRetryable = true
        )
        else -> {
            val (title, message, category) = defaultCopyForContext(context)
            UserFacingError(
                title = title,
                message = message,
                category = category,
                rawCode = rawCode,
                technicalDetails = rawDetails,
                isRetryable = true
            )
        }
    }

    private fun verificationError(rawDetails: String?, context: ErrorContext): UserFacingError {
        val message = when (context) {
            ErrorContext.DOWNLOAD_FORMATS, ErrorContext.DOWNLOAD_ACTION ->
                "Couldn’t fetch download formats right now. Try again shortly, or play the video first."
            ErrorContext.VIDEO_DETAILS, ErrorContext.PLAYBACK ->
                "YouTube temporarily blocked this video request. Try again in a moment."
            else ->
                "YouTube asked to verify this request before responding. Try again shortly."
        }
        return UserFacingError(
            title = "YouTube asked to verify this request",
            message = message,
            category = ErrorCategory.VERIFICATION,
            rawCode = "VERIFICATION_REQUIRED",
            technicalDetails = rawDetails,
            isRetryable = true
        )
    }

    private fun isVerificationSignal(lower: String): Boolean =
        lower.contains("not a bot") ||
            lower.contains("botguard") ||
            lower.contains("captcha") ||
            lower.contains("login_required") ||
            (lower.contains("sign in to confirm") && !lower.contains("age"))

    private fun defaultNetworkTitle(context: ErrorContext): String = when (context) {
        ErrorContext.DOWNLOAD_FORMATS -> "Couldn’t load formats"
        ErrorContext.DOWNLOAD_ACTION -> "Download interrupted"
        ErrorContext.CLOUD_SYNC -> "Cloud sync interrupted"
        ErrorContext.YOUTUBE_SYNC -> "YouTube sync interrupted"
        else -> "Connection issue"
    }

    private fun defaultCopyForContext(context: ErrorContext): Triple<String, String, ErrorCategory> =
        when (context) {
            ErrorContext.HOME_FEED -> Triple(
                "Couldn’t load videos",
                "Something interrupted the feed. Pull down or tap Try again.",
                ErrorCategory.NETWORK
            )
            ErrorContext.SEARCH -> Triple(
                "Search didn’t finish",
                "Couldn’t load search results right now. Try again in a moment.",
                ErrorCategory.NETWORK
            )
            ErrorContext.VIDEO_DETAILS -> Triple(
                "Couldn’t load this video",
                "Video details aren’t available right now. Try again shortly.",
                ErrorCategory.PLAYBACK
            )
            ErrorContext.DOWNLOAD_FORMATS -> Triple(
                "Couldn’t load download formats",
                "No downloadable streams could be loaded right now. Try refreshing formats.",
                ErrorCategory.PLAYBACK
            )
            ErrorContext.DOWNLOAD_ACTION -> Triple(
                "Download didn’t complete",
                "Something interrupted this download action. Please try again.",
                ErrorCategory.STORAGE
            )
            ErrorContext.PLAYBACK -> Triple(
                "Playback interrupted",
                "Couldn’t play this stream right now. Try retrying or switching quality.",
                ErrorCategory.PLAYBACK
            )
            ErrorContext.COMMENTS -> Triple(
                "Couldn’t load comments",
                "Comments aren’t available right now. Tap to try again.",
                ErrorCategory.NETWORK
            )
            ErrorContext.RELATED -> Triple(
                "Couldn’t load up next",
                "Related videos didn’t load. Try again in a moment.",
                ErrorCategory.NETWORK
            )
            ErrorContext.YOUTUBE_SYNC -> Triple(
                "YouTube sync didn’t finish",
                "Your device library is safe. Try syncing again shortly.",
                ErrorCategory.SYNC
            )
            ErrorContext.RATING -> Triple(
                "Couldn’t save rating",
                "Your rating couldn’t be synced with YouTube right now. Try again.",
                ErrorCategory.SYNC
            )
            ErrorContext.SUBSCRIPTION -> Triple(
                "Subscription saved locally",
                "Couldn’t sync this channel with YouTube right now.",
                ErrorCategory.SYNC
            )
            ErrorContext.PLAYLIST -> Triple(
                "Couldn’t update playlist",
                "The playlist change didn’t go through. Please try again.",
                ErrorCategory.SYNC
            )
            ErrorContext.CLOUD_SYNC -> Triple(
                "Cloud backup issue",
                "Couldn’t sync with Cloud Backup right now. Your local library is still safe.",
                ErrorCategory.SYNC
            )
            ErrorContext.AUTH -> Triple(
                "Sign-in couldn’t finish",
                "Something went wrong signing in. Please try again.",
                ErrorCategory.AUTH
            )
            ErrorContext.BACKUP_EXPORT -> Triple(
                "Couldn’t export backup",
                "Your backup file couldn’t be saved. Check available storage and try again.",
                ErrorCategory.BACKUP
            )
            ErrorContext.BACKUP_IMPORT -> Triple(
                "Couldn’t read backup file",
                "Make sure you selected a valid HampVid backup file and try again.",
                ErrorCategory.BACKUP
            )
            ErrorContext.APP_UPDATE -> Triple(
                "Couldn’t check for updates",
                "Update information isn’t available right now. Try again later.",
                ErrorCategory.NETWORK
            )
            ErrorContext.GENERIC -> Triple(
                "Something went wrong",
                "That action couldn’t be completed right now. Please try again.",
                ErrorCategory.UNKNOWN
            )
        }

    private fun buildRawDetails(chain: List<Throwable>, isDebug: Boolean): String {
        val text = chain.mapIndexed { idx, err ->
            val prefix = if (idx == 0) "" else "Caused by: "
            val name = err::class.java.simpleName.ifBlank { "Error" }
            val msg = err.message?.trim().orEmpty()
            if (msg.isNotEmpty()) "$prefix$name: $msg" else "$prefix$name"
        }.joinToString("\n")
        return AppErrorRedactor.sanitize(text, redactSensitive = !isDebug)
    }

    private fun buildYouTubeApiDetails(
        baseDetails: String,
        api: YouTubeApiException,
        isDebug: Boolean
    ): String {
        val header = listOfNotNull("HTTP ${api.code}", api.reason?.takeIf { it.isNotBlank() }).joinToString(" · ")
        val body = api.rawBody?.trim().orEmpty()
        val combined = buildString {
            append(header)
            if (baseDetails.isNotBlank() && !baseDetails.contains(header)) {
                append('\n')
                append(baseDetails)
            } else if (baseDetails.isNotBlank()) {
                clear()
                append(baseDetails)
            }
            if (body.isNotEmpty() && !toString().contains(body)) {
                append("\nResponse: ")
                append(body)
            }
        }
        return AppErrorRedactor.sanitize(combined, redactSensitive = !isDebug)
    }
}

