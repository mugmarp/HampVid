package com.hamp.vid.domain

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String? = null,
    val isPrerelease: Boolean = false
)

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpToDate(val currentVersion: String, val checkedAtMs: Long) : AppUpdateState()
    data class UpdateAvailable(
        val currentVersion: String,
        val release: AppReleaseInfo,
        val checkedAtMs: Long
    ) : AppUpdateState()
    data class Error(
        val message: String,
        val errorDetail: UserFacingError? = null
    ) : AppUpdateState()
}

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList()
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        val core = compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)
        if (core != 0) return core

        val aPre = this.preRelease
        val bPre = other.preRelease
        if (aPre.isEmpty() && bPre.isEmpty()) return 0
        // Stable release (no prerelease) is newer than any prerelease of the same version.
        if (aPre.isEmpty()) return 1
        if (bPre.isEmpty()) return -1

        val count = minOf(aPre.size, bPre.size)
        for (i in 0 until count) {
            val a = aPre[i]
            val b = bPre[i]
            if (a == b) continue
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            return when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // Numeric identifiers have lower precedence than non-numeric.
                bNum != null -> 1
                else -> a.compareTo(b)
            }
        }
        return aPre.size.compareTo(bPre.size)
    }
}

object AppUpdateLogic {
    const val GITHUB_OWNER = "mugmarp"
    const val GITHUB_REPO = "HampVid"
    const val GITHUB_REPO_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO"
    const val GITHUB_RELEASES_URL = "$GITHUB_REPO_URL/releases"
    const val GITHUB_LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val UPDATE_CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L

    private val SEMVER_REGEX = Regex(
        """^v?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""",
        RegexOption.IGNORE_CASE
    )
    private val ALLOWED_PATH_PREFIX = "/$GITHUB_OWNER/$GITHUB_REPO"

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    fun parseSemVer(raw: String): SemVer? {
        val match = SEMVER_REGEX.matchEntire(raw.trim()) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val pre = match.groupValues[4]
            .takeIf { it.isNotEmpty() }
            ?.split('.')
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        return SemVer(major, minor, patch, pre)
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val cand = parseSemVer(candidate) ?: return false
        val curr = parseSemVer(current) ?: return false
        return cand > curr
    }

    /**
     * Restricts external release links strictly to canonical HTTPS URLs under
     * github.com/mugmarp/HampVid to prevent scheme injection, path traversal, or spoofed hosts.
     */
    fun sanitizeGitHubUrl(rawUrl: String?, fallback: String = GITHUB_RELEASES_URL): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        if (trimmed.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return fallback
        val lowerRaw = trimmed.lowercase(Locale.US)
        if ("%2e" in lowerRaw || "%2f" in lowerRaw || "%5c" in lowerRaw) return fallback
        return runCatching {
            val parsed = URI(trimmed)
            val normalized = parsed.normalize()
            val scheme = normalized.scheme?.lowercase(Locale.US)
            val host = normalized.host?.lowercase(Locale.US)
            val path = normalized.path.orEmpty()
            val safePort = normalized.port == -1 || normalized.port == 443
            val noTraversal = ".." !in path.split('/')
            val allowedPath = path.equals(ALLOWED_PATH_PREFIX, ignoreCase = true) ||
                path.startsWith("$ALLOWED_PATH_PREFIX/", ignoreCase = true)
            if (scheme == "https" &&
                host == "github.com" &&
                normalized.rawUserInfo == null &&
                safePort &&
                noTraversal &&
                allowedPath
            ) {
                "https://github.com$path"
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }

    /**
     * Converts common GitHub release Markdown into clean plain text without activating untrusted links.
     */
    fun formatReleaseNotesPlainText(raw: String): String {
        if (raw.isBlank()) return ""
        val linkRegex = Regex("""\[([^\]]+)]\([^)]+\)""")
        val headingRegex = Regex("""^#{1,6}\s+""")
        val bulletRegex = Regex("""^[-*]\s+""")
        val boldItalicRegex = Regex("""(\*\*|__|\*|`)""")
        return raw.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> ""
                else -> trimmed
                    .replace(headingRegex, "")
                    .replace(bulletRegex, "• ")
                    .replace(linkRegex, "$1")
                    .replace(boldItalicRegex, "")
                    .trimEnd()
            }
        }.trim()
    }

    fun canCheckAutomatically(
        lastCheckAtMs: Long,
        nowMs: Long,
        cooldownMs: Long = UPDATE_CHECK_COOLDOWN_MS
    ): Boolean {
        if (lastCheckAtMs <= 0L) return true
        if (nowMs < lastCheckAtMs) return true
        return (nowMs - lastCheckAtMs) >= cooldownMs
    }

    fun formatPublishedDate(iso8601: String?): String? {
        val raw = iso8601?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(raw)
            }.getOrNull()
            if (parsed != null) {
                return SimpleDateFormat("MMM d, yyyy", Locale.US).format(parsed)
            }
        }
        return null
    }

    fun formatRelativeLastChecked(timestampMs: Long, nowMs: Long): String {
        if (timestampMs <= 0L) return "Not checked yet"
        val elapsedMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val minutes = elapsedMs / 60_000L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            minutes < 1L -> "Checked just now"
            hours < 1L -> "Checked ${minutes}m ago"
            days < 1L -> "Checked ${hours}h ago"
            days == 1L -> "Checked yesterday"
            else -> "Checked ${days}d ago"
        }
    }
}
