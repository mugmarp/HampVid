package com.hamp.vid.domain

/**
 * High-level user-facing error categories used to choose clear titles, icons,
 * and recovery actions without leaking internal exception names.
 */
enum class ErrorCategory {
    NETWORK,
    VERIFICATION,
    AUTH,
    QUOTA,
    PERMISSION,
    STORAGE,
    PLAYBACK,
    NOT_FOUND,
    SYNC,
    BACKUP,
    UNKNOWN
}

/**
 * Context hint passed to the error mapper so fallback copy matches what the
 * user was actually trying to do (e.g., loading download formats vs syncing).
 */
enum class ErrorContext {
    GENERIC,
    HOME_FEED,
    SEARCH,
    VIDEO_DETAILS,
    DOWNLOAD_FORMATS,
    DOWNLOAD_ACTION,
    PLAYBACK,
    COMMENTS,
    RELATED,
    YOUTUBE_SYNC,
    RATING,
    SUBSCRIPTION,
    PLAYLIST,
    CLOUD_SYNC,
    AUTH,
    BACKUP_EXPORT,
    BACKUP_IMPORT,
    APP_UPDATE
}

/**
 * Structured representation for every user-visible error:
 * - [title] and [message] are always plain, helpful language.
 * - [technicalDetails] holds the raw diagnostic context behind a tap-to-expand toggle.
 */
data class UserFacingError(
    val title: String,
    val message: String,
    val category: ErrorCategory = ErrorCategory.UNKNOWN,
    val rawCode: String? = null,
    val technicalDetails: String? = null,
    val isRetryable: Boolean = true,
    val actionLabel: String? = null
) {
    val hasTechnicalDetails: Boolean
        get() = !technicalDetails.isNullOrBlank() || !rawCode.isNullOrBlank()

    fun copyableReport(): String = buildString {
        appendLine("Error: $title")
        if (!rawCode.isNullOrBlank()) {
            appendLine("Code: $rawCode")
        }
        appendLine("Summary: $message")
        if (!technicalDetails.isNullOrBlank()) {
            appendLine()
            appendLine("Technical details:")
            append(technicalDetails.trim())
        }
    }.trim()
}

/**
 * Strips secrets and personal identifiers from technical detail strings before
 * displaying or copying them in release builds.
 */
object AppErrorRedactor {
    private val BEARER_TOKEN_REGEX = Regex("""(?i)\b(bearer|token|access_token|id_token|refresh_token|authorization)\s*[:=]\s*["']?[\w\-.~+/=]+["']?""")
    private val RAW_BEARER_REGEX = Regex("""(?i)\bBearer\s+[\w\-.~+/=]{8,}""")
    private val QUERY_SECRET_REGEX = Regex("""(?i)([?&](?:key|api_key|apikey|token|access_token|auth|signature|sig|po_token|uid|user_id)=)[^&\s"'<>]+""")
    private val EMAIL_REGEX = Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""")
    private val JSON_SENSITIVE_FIELD_REGEX = Regex("""(?i)("(?:userId|uid|email|idToken|accessToken|refreshToken)"\s*:\s*")[^"]*(")""")
    private val USERS_PATH_UID_REGEX = Regex("""(\busers/)[^/"'\s,}]+""")

    fun sanitize(raw: String, redactSensitive: Boolean): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val tokenRedacted = trimmed
            .replace(RAW_BEARER_REGEX, "Bearer [redacted]")
            .replace(BEARER_TOKEN_REGEX) { match -> "${match.groupValues[1]}=[redacted]" }
            .replace(QUERY_SECRET_REGEX) { match -> "${match.groupValues[1]}[redacted]" }
        if (!redactSensitive) return tokenRedacted
        return tokenRedacted
            .replace(JSON_SENSITIVE_FIELD_REGEX) { match -> "${match.groupValues[1]}[redacted]${match.groupValues[2]}" }
            .replace(USERS_PATH_UID_REGEX) { match -> "${match.groupValues[1]}[redacted]" }
            .replace(EMAIL_REGEX, "[email-redacted]")
    }
}
