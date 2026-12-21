package com.hamp.vid.data

import com.hamp.vid.BuildConfig
import com.hamp.vid.domain.AppReleaseInfo
import com.hamp.vid.domain.AppUpdateLogic
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed class GitHubReleaseFetchResult {
    data class Found(val release: AppReleaseInfo) : GitHubReleaseFetchResult()
    data object NoReleases : GitHubReleaseFetchResult()
    data class Failed(val message: String) : GitHubReleaseFetchResult()
}

interface GitHubReleaseApi {
    suspend fun fetchLatestRelease(): GitHubReleaseFetchResult
}

class GitHubReleaseClient(
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val apiUrl: String = AppUpdateLogic.GITHUB_LATEST_RELEASE_API_URL
) : GitHubReleaseApi {

    override suspend fun fetchLatestRelease(): GitHubReleaseFetchResult {
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "HampVid-Android/${BuildConfig.VERSION_NAME}")
            .build()

        val call = httpClient.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resume(GitHubReleaseFetchResult.Failed("Couldn't reach GitHub. Check your connection."))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val result = when {
                            res.code == 404 -> GitHubReleaseFetchResult.NoReleases
                            res.code == 403 || res.code == 429 ->
                                GitHubReleaseFetchResult.Failed("GitHub rate limit reached. Try again later.")
                            !res.isSuccessful ->
                                GitHubReleaseFetchResult.Failed("Update check failed (HTTP ${res.code}).")
                            else -> {
                                val contentLength = res.body?.contentLength() ?: -1L
                                if (contentLength > MAX_RESPONSE_BYTES) {
                                    GitHubReleaseFetchResult.Failed("GitHub response was unexpectedly large.")
                                } else {
                                    val bodyText = readBoundedBody(res)
                                    if (bodyText == null) {
                                        GitHubReleaseFetchResult.Failed("GitHub response was unexpectedly large.")
                                    } else {
                                        parseLatestReleaseJson(bodyText)
                                    }
                                }
                            }
                        }
                        if (cont.isActive) cont.resume(result)
                    }
                }
            })
        }
    }

    companion object {
        private const val MAX_NOTES_LENGTH = 8_000
        internal const val MAX_RESPONSE_BYTES = 512_000L

        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(4_000L, TimeUnit.MILLISECONDS)
                .readTimeout(5_000L, TimeUnit.MILLISECONDS)
                .callTimeout(7_000L, TimeUnit.MILLISECONDS)
                .build()
        }

        val shared: GitHubReleaseClient by lazy { GitHubReleaseClient() }

        private fun readBoundedBody(response: Response): String? {
            val body = response.body ?: return ""
            val source = body.source()
            source.request(MAX_RESPONSE_BYTES + 1L)
            if (source.buffer.size > MAX_RESPONSE_BYTES) return null
            return source.buffer.clone().readUtf8()
        }

        internal fun parseLatestReleaseJson(rawBody: String): GitHubReleaseFetchResult {
            val trimmed = rawBody.trim()
            if (!trimmed.startsWith("{")) {
                return GitHubReleaseFetchResult.Failed("Unexpected response from GitHub.")
            }
            return runCatching {
                val obj = JSONObject(trimmed)
                if (obj.optBoolean("draft", false)) {
                    return@runCatching GitHubReleaseFetchResult.NoReleases
                }
                val tag = obj.optString("tag_name").trim()
                if (tag.isEmpty()) {
                    return@runCatching GitHubReleaseFetchResult.NoReleases
                }
                if (AppUpdateLogic.parseSemVer(tag) == null) {
                    return@runCatching GitHubReleaseFetchResult.Failed(
                        "Latest release ($tag) can't be compared automatically. Check GitHub Releases."
                    )
                }
                val version = AppUpdateLogic.normalizeVersion(tag)
                val title = obj.optString("name").trim().ifEmpty { "HampVid $tag" }
                val rawNotes = obj.optString("body").trim()
                val notes = if (rawNotes.length > MAX_NOTES_LENGTH) {
                    rawNotes.take(MAX_NOTES_LENGTH).trimEnd() + "\n…"
                } else {
                    rawNotes
                }
                val safeUrl = AppUpdateLogic.sanitizeGitHubUrl(
                    rawUrl = obj.optString("html_url"),
                    fallback = AppUpdateLogic.GITHUB_RELEASES_URL
                )
                val publishedAt = obj.optString("published_at").trim().ifEmpty { null }
                val prerelease = obj.optBoolean("prerelease", false)

                GitHubReleaseFetchResult.Found(
                    AppReleaseInfo(
                        tagName = tag,
                        versionName = version,
                        title = title,
                        releaseNotes = notes,
                        htmlUrl = safeUrl,
                        publishedAt = publishedAt,
                        isPrerelease = prerelease
                    )
                )
            }.getOrElse {
                GitHubReleaseFetchResult.Failed("Couldn't read release details from GitHub.")
            }
        }
    }
}
