package com.hamp.vid.data.innertube

import com.hamp.vid.domain.AudioTrackSupport
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.LinkedHashMap

/**
 * Facade for resolving ciphered YouTube stream URLs, signature timestamps, WAA keys,
 * and mapping InnerTube `streamingData` formats into [PlaybackSource] candidates.
 */
object CipherDecipherer {

    private val nSolutionMutex = Mutex()
    private val nSolutionCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
    }

    fun initDiskCache(baseCacheDir: File?) = PlayerScriptRepository.initDiskCache(baseCacheDir)

    suspend fun extractWaaApiKey(
        httpClient: OkHttpClient,
        playerIdHint: String? = null
    ): String? = PlayerScriptRepository.extractWaaApiKey(httpClient, playerIdHint)

    private val stsFailureGuards = java.util.concurrent.ConcurrentHashMap<String, DecipherFailureGuard>()

    suspend fun getSignatureTimestamp(
        httpClient: OkHttpClient,
        playerIdHint: String? = null
    ): Int? {
        val guard = stsFailureGuards.getOrPut(playerIdHint ?: "default") { DecipherFailureGuard() }
        val now = System.currentTimeMillis()
        if (guard.isBlocked(now)) return null
        val sts = runCatching { PlayerScriptRepository.getSignatureTimestamp(httpClient, playerIdHint) }
            .onFailure { guard.recordFailure(now) }
            .getOrNull()
        if (sts == null) guard.recordFailure(now) else guard.clear()
        return sts
    }

    fun extractPlayerId(playerResponse: JSONObject): String? =
        PlayerScriptRepository.extractPlayerId(playerResponse)

    /**
     * Exposed for deterministic JVM verification against live or captured player bundles.
     */
    internal fun decipherForTest(
        playerJs: String,
        s: String? = null,
        n: String? = null
    ): Pair<String?, String?> {
        val cache = PlayerJsParser.parsePlayerScript(playerJs)
        val solvedSig = s?.let { sig ->
            when {
                cache.sigOps != null -> PlayerJsEvaluator.applySigOps(sig, cache.sigOps)
                cache.modernSig != null -> PlayerJsEvaluator.evaluateRhinoModernCall(
                    fnName = cache.modernSig.fnName,
                    arg1 = cache.modernSig.arg1,
                    arg2 = cache.modernSig.arg2,
                    input = sig,
                    prelude = cache.modernSig.prelude
                )
                cache.sigBody != null && cache.sigParam != null -> PlayerJsEvaluator.evaluateRhinoTransform(
                    input = sig,
                    paramName = cache.sigParam,
                    fnBody = cache.sigBody,
                    prelude = cache.sigJsSnippet
                )
                else -> null
            }
        }
        val solvedN = n?.let { nVal ->
            when {
                cache.modernN != null -> PlayerJsEvaluator.evaluateRhinoModernCall(
                    fnName = cache.modernN.fnName,
                    arg1 = cache.modernN.arg1,
                    arg2 = cache.modernN.arg2,
                    input = nVal,
                    prelude = cache.modernN.prelude
                )
                !cache.nFnBody.isNullOrBlank() -> PlayerJsEvaluator.evaluateRhinoTransform(
                    input = nVal,
                    paramName = cache.nFnParam?.takeIf { it.isNotBlank() } ?: "a",
                    fnBody = cache.nFnBody,
                    prelude = cache.nPrelude
                )
                else -> null
            }
        }
        return solvedSig to solvedN
    }

    private suspend fun solveNParam(
        playerId: String,
        n: String,
        cache: PlayerJsParser.CipheredPlayerCache
    ): String {
        val cacheKey = "$playerId:$n"
        nSolutionMutex.withLock {
            nSolutionCache[cacheKey]?.let { return it }
        }
        val result = when {
            cache.modernN != null -> PlayerJsEvaluator.evaluateRhinoModernCall(
                fnName = cache.modernN.fnName,
                arg1 = cache.modernN.arg1,
                arg2 = cache.modernN.arg2,
                input = n,
                prelude = cache.modernN.prelude
            )
            !cache.nFnBody.isNullOrBlank() -> PlayerJsEvaluator.evaluateRhinoTransform(
                input = n,
                paramName = cache.nFnParam?.takeIf { it.isNotBlank() } ?: "a",
                fnBody = cache.nFnBody,
                prelude = cache.nPrelude
            )
            else -> throw IllegalStateException("The n challenge could not be resolved.")
        }
        if (result.isBlank() || result.startsWith("enhanced_except_") || result == n) {
            throw IllegalStateException("Invalid n challenge result.")
        }
        nSolutionMutex.withLock {
            nSolutionCache[cacheKey] = result
        }
        return result
    }

    private data class ParsedCipher(val url: String, val s: String?, val sp: String)

    private fun parseSignatureCipher(cipherStr: String): ParsedCipher? {
        if (cipherStr.isBlank()) return null
        val params = mutableMapOf<String, String>()
        for (pair in cipherStr.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                params[key] = value
            }
        }
        val url = params["url"] ?: return null
        return ParsedCipher(
            url = url,
            s = params["s"],
            sp = params["sp"] ?: "sig"
        )
    }

    suspend fun extractPlaybackCandidates(
        httpClient: OkHttpClient,
        streamingData: JSONObject?,
        playerResponse: JSONObject?,
        playerIdHint: String? = null,
        poToken: String? = null
    ): List<PlaybackSource> = withContext(Dispatchers.Default) {
        if (streamingData == null) return@withContext emptyList()
        val ttl = streamingData.optString("expiresInSeconds").toLongOrNull()
        val responseExpiry = if (ttl != null && ttl > 0) System.currentTimeMillis() + ttl * 1000L else null

        var effectivePlayerId = playerResponse?.let { extractPlayerId(it) } ?: playerIdHint
        var playerCacheEntry: PlayerJsParser.CipheredPlayerCache? = null

        fun attachPoToken(urlStr: String): String {
            if (poToken.isNullOrBlank()) return urlStr
            val parsed = urlStr.toHttpUrlOrNull() ?: return urlStr
            return if (parsed.queryParameter("pot") != null) urlStr
            else parsed.newBuilder().setQueryParameter("pot", poToken).build().toString()
        }

        suspend fun resolveUrl(fmt: JSONObject): String? {
            val directUrl = fmt.optString("url").takeIf { it.isNotBlank() }
            if (directUrl != null && directUrl.startsWith("https://")) {
                val parsed = directUrl.toHttpUrlOrNull() ?: return null
                if (parsed.queryParameter("n") == null) return attachPoToken(directUrl)
            }
            val cipherRaw = fmt.optString("signatureCipher").takeIf { it.isNotBlank() }
                ?: fmt.optString("cipher").takeIf { it.isNotBlank() }
            val parsedCipher = if (directUrl == null && cipherRaw != null) parseSignatureCipher(cipherRaw) else null
            val rawUri = directUrl ?: parsedCipher?.url ?: return null
            val httpUrl = rawUri.toHttpUrlOrNull() ?: return null
            if (!httpUrl.isHttps) return null

            val nParam = httpUrl.queryParameter("n")
            if (parsedCipher?.s == null && nParam == null) return attachPoToken(rawUri)

            val isCiphered = parsedCipher?.s != null
            if (effectivePlayerId == null) {
                effectivePlayerId = PlayerScriptRepository.getOrFetchPlayerId(httpClient, playerResponse)
            }
            val pid = effectivePlayerId ?: return null
            val cache = playerCacheEntry ?: runCatching {
                PlayerScriptRepository.loadPlayerCache(httpClient, pid).also { playerCacheEntry = it }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull() ?: return null

            val builder = httpUrl.newBuilder()
            if (isCiphered) {
                val cipher = parsedCipher
                val sVal = cipher.s
                val signature = when {
                    cache.sigOps != null -> PlayerJsEvaluator.applySigOps(sVal, cache.sigOps)
                    cache.modernSig != null -> runCatching {
                        PlayerJsEvaluator.evaluateRhinoModernCall(
                            fnName = cache.modernSig.fnName,
                            arg1 = cache.modernSig.arg1,
                            arg2 = cache.modernSig.arg2,
                            input = sVal,
                            prelude = cache.modernSig.prelude
                        )
                    }.getOrNull().orEmpty()
                    cache.sigBody != null && cache.sigParam != null -> runCatching {
                        PlayerJsEvaluator.evaluateRhinoTransform(
                            input = sVal,
                            paramName = cache.sigParam,
                            fnBody = cache.sigBody,
                            prelude = cache.sigJsSnippet
                        )
                    }.getOrNull().orEmpty()
                    else -> ""
                }
                if (signature.isEmpty()) return null
                builder.setQueryParameter(cipher.sp, signature)
            }
            if (nParam != null) {
                val solved = runCatching { solveNParam(pid, nParam, cache) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull() ?: return null
                builder.setQueryParameter("n", solved)
            }
            if (!poToken.isNullOrBlank() && httpUrl.queryParameter("pot") == null) {
                builder.setQueryParameter("pot", poToken)
            }
            return builder.build().toString()
        }

        fun parseRange(obj: JSONObject?): String? {
            if (obj == null) return null
            val start = obj.optString("start").takeIf { it.isNotBlank() }?.toLongOrNull() ?: return null
            val end = obj.optString("end").takeIf { it.isNotBlank() }?.toLongOrNull() ?: return null
            if (start < 0L || end < start) return null
            return "$start-$end"
        }

        fun buildMetadata(uri: String, fmt: JSONObject?): PlaybackSource {
            val rawMime = fmt?.optString("mimeType")?.takeIf { it.isNotBlank() }
            val mimeType = rawMime?.substringBefore(';')?.trim()?.lowercase()
            val codecs = rawMime?.let {
                Regex("""codecs\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                    .find(it)?.groupValues?.get(1)
                    ?.split(',')?.map { c -> c.trim() }?.filter { c -> c.isNotEmpty() }
            } ?: emptyList()
            val container = when {
                mimeType?.endsWith("/mp4") == true -> MediaContainer.MP4
                mimeType?.endsWith("/webm") == true -> MediaContainer.WEBM
                mimeType == "audio/mpeg" -> MediaContainer.MP3
                mimeType?.endsWith("/ogg") == true -> MediaContainer.OGG
                else -> null
            }
            val urlExpiry = uri.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()?.takeIf { it > 0 }?.times(1000L)
            val expiresAt = when {
                responseExpiry != null && urlExpiry != null -> minOf(responseExpiry, urlExpiry)
                else -> responseExpiry ?: urlExpiry
            }
            val audioTrackObj = fmt?.optJSONObject("audioTrack")
            val audioTrackId = audioTrackObj?.optString("id")?.takeIf { it.isNotBlank() }
            val audioTrackDisplayName = audioTrackObj?.optString("displayName")?.takeIf { it.isNotBlank() }
            val audioIsDefault = audioTrackObj?.optBoolean("audioIsDefault", false) ?: false
            val isDescriptiveAudio = AudioTrackSupport.isDescriptiveTrack(audioTrackId, audioTrackDisplayName)
            val audioLanguage = AudioTrackSupport.parseLanguageCode(audioTrackId, audioTrackDisplayName)
            val isOriginalAudio = if (audioTrackObj == null) {
                true
            } else {
                !isDescriptiveAudio && (
                    audioIsDefault ||
                        audioTrackId?.contains("original", ignoreCase = true) == true ||
                        audioTrackDisplayName?.contains("original", ignoreCase = true) == true
                    )
            }
            return PlaybackSource(
                uri = uri,
                contentType = ContentType.PROGRESSIVE,
                qualityLabel = "",
                formatId = if (fmt != null && fmt.has("itag")) fmt.optInt("itag").toString() else null,
                mimeType = mimeType,
                codecs = codecs,
                container = container,
                expiresAt = expiresAt,
                bitrate = fmt?.optLong("bitrate")?.takeIf { it > 0 },
                width = fmt?.optInt("width")?.takeIf { it > 0 },
                height = fmt?.optInt("height")?.takeIf { it > 0 },
                audioChannels = fmt?.optInt("audioChannels")?.takeIf { it > 0 },
                audioSampleRate = fmt?.optString("audioSampleRate")?.toIntOrNull(),
                contentLength = fmt?.optString("contentLength")?.takeIf { it.isNotBlank() },
                fps = fmt?.optInt("fps")?.takeIf { it > 0 },
                initRange = parseRange(fmt?.optJSONObject("initRange")),
                indexRange = parseRange(fmt?.optJSONObject("indexRange")),
                approxDurationMs = fmt?.optString("approxDurationMs")?.toLongOrNull()?.takeIf { it > 0L },
                isOriginalAudio = isOriginalAudio,
                audioTrackId = audioTrackId,
                audioTrackDisplayName = audioTrackDisplayName,
                audioLanguage = audioLanguage,
                audioIsDefault = audioIsDefault,
                isDescriptiveAudio = isDescriptiveAudio
            )
        }

        val candidates = mutableListOf<PlaybackSource>()

        val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
        if (hlsUrl != null && hlsUrl.toHttpUrlOrNull()?.isHttps == true) {
            val finalHlsUrl = if ("/api/manifest/hls_" in hlsUrl) hlsUrl else attachPoToken(hlsUrl)
            candidates.add(
                buildMetadata(finalHlsUrl, null).copy(
                    contentType = ContentType.HLS,
                    qualityLabel = "Auto (HLS Adaptive)"
                )
            )
        }

        val formats = streamingData.optJSONArray("formats") ?: JSONArray()
        for (i in 0 until formats.length()) {
            val fmt = formats.optJSONObject(i) ?: continue
            val resolved = resolveUrl(fmt) ?: continue
            val base = buildMetadata(resolved, fmt)
            val label = fmt.optString("qualityLabel").takeIf { it.isNotBlank() }
                ?: base.height?.let { "${it}p" } ?: "MP4"
            candidates.add(
                base.copy(
                    contentType = ContentType.PROGRESSIVE,
                    qualityLabel = label,
                    isAdaptive = false
                )
            )
        }

        val adaptive = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        for (i in 0 until adaptive.length()) {
            val fmt = adaptive.optJSONObject(i) ?: continue
            val mime = fmt.optString("mimeType").lowercase()
            val resolved = resolveUrl(fmt) ?: continue
            val base = buildMetadata(resolved, fmt)
            if (mime.startsWith("video/")) {
                val label = fmt.optString("qualityLabel").takeIf { it.isNotBlank() }
                    ?: base.height?.let { "${it}p" } ?: "Video"
                candidates.add(
                    base.copy(
                        contentType = ContentType.ADAPTIVE_VIDEO,
                        qualityLabel = label,
                        isAdaptive = true
                    )
                )
            } else if (mime.startsWith("audio/")) {
                val aq = fmt.optString("audioQuality").takeIf { it.isNotBlank() }
                val label = if (aq != null) "Audio (${aq.removePrefix("AUDIO_QUALITY_")})" else "Audio"
                candidates.add(
                    base.copy(
                        contentType = ContentType.AUDIO,
                        qualityLabel = label,
                        isAdaptive = true
                    )
                )
            }
        }

        return@withContext candidates
    }

    fun formatDuration(seconds: Int): String {
        val safe = maxOf(0, seconds)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%d:%02d".format(m, s)
        }
    }

    fun cleanText(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        return input
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .trim()
    }
}
