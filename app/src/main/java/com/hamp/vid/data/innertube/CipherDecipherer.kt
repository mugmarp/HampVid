package com.hamp.vid.data.innertube

import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.Context as RhinoContext
import java.io.IOException
import java.net.URLDecoder
import java.util.LinkedHashMap

object CipherDecipherer {

    private enum class SigOpType { SWAP, REVERSE, SPLICE }
    private data class SigOperation(val op: SigOpType, val arg: Int)
    private data class CipheredPlayerCache(
        val sigOps: List<SigOperation>?,
        val nFnParam: String?,
        val nFnBody: String?,
        val sts: Int? = null
    )

    private val cacheMutex = Mutex()
    private val playerCache = object : LinkedHashMap<String, CipheredPlayerCache>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CipheredPlayerCache>?): Boolean = size > 8
    }

    @Volatile
    private var cachedGlobalPlayerId: String? = null

    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"

    private suspend fun fetchText(httpClient: OkHttpClient, url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Fetch failed (${resp.code}) for $url")
            resp.body?.string() ?: ""
        }
    }

    private fun extractSigOps(js: String): List<SigOperation> {
        val sigPat1 = Regex("""\b([a-zA-Z0-9$]{2,})\s*=\s*function\s*\([a-z]\)\s*\{[^}]*\.split\s*\(\s*""\s*\)[^}]*\.join\s*\(\s*""\s*\)""")
        val sigPat2 = Regex("""([a-zA-Z$][a-zA-Z0-9$]*)\s*=\s*function\([a-z]\)\{a=a\.split\(""\);([a-zA-Z0-9$]{2,})""")
        val sigFnMatch = sigPat1.find(js) ?: sigPat2.find(js)
            ?: throw IllegalStateException("Could not find signature function in base.js")
        val fnName = sigFnMatch.groupValues[1]
        val escapedFn = Regex.escape(fnName)
        val fnBodyMatch = Regex("""$escapedFn\s*=\s*function\s*\([a-z]\)\s*\{([^}]+)\}""").find(js)
            ?: throw IllegalStateException("Could not extract sig function body")
        val body = fnBodyMatch.groupValues[1]

        val helperMatch = Regex(""";([a-zA-Z$][a-zA-Z0-9$]*)\.[a-zA-Z$]""").find(body)
            ?: throw IllegalStateException("Could not find helper object name")
        val helperName = helperMatch.groupValues[1]
        val escapedHelper = Regex.escape(helperName)
        val helperBodyMatch = Regex("""var $escapedHelper\s*=\s*\{([\s\S]+?)\}\s*;""").find(js)
            ?: throw IllegalStateException("Could not find helper object $helperName")
        val helperBody = helperBodyMatch.groupValues[1]

        val methodMap = mutableMapOf<String, SigOpType>()
        Regex("""([a-zA-Z$][a-zA-Z0-9$]*)\s*:\s*function\s*\(a\)\s*\{a\.reverse\(\)\}""")
            .find(helperBody)?.let { methodMap[it.groupValues[1]] = SigOpType.REVERSE }
        Regex("""([a-zA-Z$][a-zA-Z0-9$]*)\s*:\s*function\s*\(a,b\)\s*\{a\.splice\(0,b\)\}""")
            .find(helperBody)?.let { methodMap[it.groupValues[1]] = SigOpType.SPLICE }
        Regex("""([a-zA-Z$][a-zA-Z0-9$]*)\s*:\s*function\s*\(a,b\)\s*\{var c=a\[0\];a\[0\]=a\[b(?:%a\.length)?\];a\[b(?:%a\.length)?\]=c\}""")
            .find(helperBody)?.let { methodMap[it.groupValues[1]] = SigOpType.SWAP }

        val callRegex = Regex("""$escapedHelper\.([a-zA-Z$][a-zA-Z0-9$]*)\(a(?:,(\d+))?\)""")
        val ops = mutableListOf<SigOperation>()
        for (m in callRegex.findAll(body)) {
            val opType = methodMap[m.groupValues[1]] ?: throw IllegalStateException("Unknown sig method")
            val argStr = m.groupValues[2]
            if (opType != SigOpType.REVERSE && argStr.isEmpty()) {
                throw IllegalStateException("Missing argument for sig method")
            }
            ops.add(SigOperation(opType, if (argStr.isEmpty()) 0 else argStr.toInt()))
        }
        if (ops.isEmpty()) throw IllegalStateException("No sig operations extracted")
        return ops
    }

    private fun findBalancedBraceBody(js: String, openBraceIdx: Int): String? {
        if (openBraceIdx < 0 || openBraceIdx >= js.length || js[openBraceIdx] != '{') return null
        var depth = 0
        var i = openBraceIdx
        var quote: Char? = null
        var escaped = false
        while (i < js.length) {
            val ch = js[i]
            if (quote != null) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == quote) {
                    quote = null
                }
                i++
                continue
            }
            when (ch) {
                '\'', '"', '`' -> quote = ch
                '/' -> {
                    val next = js.getOrNull(i + 1)
                    if (next == '/') {
                        val nl = js.indexOf('\n', i + 2)
                        i = if (nl == -1) js.length else nl + 1
                        continue
                    } else if (next == '*') {
                        val end = js.indexOf("*/", i + 2)
                        i = if (end == -1) js.length else end + 2
                        continue
                    }
                }
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return js.substring(openBraceIdx + 1, i)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun extractNFn(js: String): Pair<String, String>? {
        val patterns = listOf(
            Regex("""\.get\("n"\)\)&&\(b=([a-zA-Z$][a-zA-Z0-9$]*)\([a-z]\)"""),
            Regex("""[a-z]=([a-zA-Z$][a-zA-Z0-9$]*)\([a-z]\);[^;]*enhanced_except""")
        )
        val fnName = patterns.firstNotNullOfOrNull { it.find(js)?.groupValues?.get(1) } ?: return null
        val escapedName = Regex.escape(fnName)
        val headerMatch = Regex("""$escapedName\s*=\s*function\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{""").find(js)
            ?: return null
        val param = headerMatch.groupValues[1]
        val openBraceIdx = headerMatch.range.last
        val body = findBalancedBraceBody(js, openBraceIdx) ?: return null
        return param to body
    }

    private suspend fun loadPlayerCache(httpClient: OkHttpClient, playerId: String): CipheredPlayerCache {
        cacheMutex.withLock {
            playerCache[playerId]?.let { return it }
        }
        val js = fetchText(httpClient, "https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js")
        val sigOps = runCatching { extractSigOps(js) }.getOrNull()
        val nFn = extractNFn(js)
        val sts = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})""").find(js)?.groupValues?.get(1)?.toIntOrNull()
        if (sigOps == null && nFn == null && sts == null) {
            throw IllegalStateException("The player challenge format is unsupported.")
        }
        val entry = CipheredPlayerCache(sigOps, nFn?.first, nFn?.second, sts)
        cacheMutex.withLock {
            playerCache[playerId] = entry
        }
        return entry
    }

    suspend fun getSignatureTimestamp(httpClient: OkHttpClient): Int? {
        val pid = getOrFetchPlayerId(httpClient, null) ?: return null
        return runCatching { loadPlayerCache(httpClient, pid).sts }.getOrNull()
    }

    private fun applySigOps(sig: String, ops: List<SigOperation>): String {
        val chars = sig.toMutableList()
        for (op in ops) {
            when (op.op) {
                SigOpType.REVERSE -> chars.reverse()
                SigOpType.SPLICE -> {
                    val count = op.arg.coerceIn(0, chars.size)
                    repeat(count) { chars.removeAt(0) }
                }
                SigOpType.SWAP -> {
                    if (chars.isNotEmpty()) {
                        val idx = op.arg % chars.size
                        val tmp = chars[0]
                        chars[0] = chars[idx]
                        chars[idx] = tmp
                    }
                }
            }
        }
        return chars.joinToString("")
    }

    private fun solveNParam(n: String, nFnParam: String?, nFnBody: String?): String {
        if (nFnBody.isNullOrBlank()) throw IllegalStateException("The n challenge could not be resolved.")
        val param = nFnParam?.takeIf { it.isNotBlank() } ?: "a"
        val rhino = RhinoContext.enter()
        return try {
            rhino.optimizationLevel = -1
            val scope = rhino.initStandardObjects()
            val script = "(function($param){$nFnBody})(${JSONObject.quote(n)})"
            val result = rhino.evaluateString(scope, script, "n-solver", 1, null)?.toString()
            if (result.isNullOrBlank() || result.startsWith("enhanced_except_")) {
                throw IllegalStateException("Invalid n challenge result.")
            }
            result
        } finally {
            RhinoContext.exit()
        }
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

    fun extractPlayerId(playerResponse: JSONObject): String? {
        val pattern = Regex("""/s/player/([a-zA-Z0-9_-]+)/""")
        playerResponse.optJSONObject("assets")?.optString("js")?.let { js ->
            pattern.find(js)?.groupValues?.get(1)?.let { return it }
        }
        val streaming = playerResponse.optJSONObject("streamingData")
        streaming?.optString("hlsManifestUrl")?.let { hls ->
            pattern.find(hls)?.groupValues?.get(1)?.let { return it }
        }
        for (arrayKey in listOf("adaptiveFormats", "formats")) {
            val arr = streaming?.optJSONArray(arrayKey) ?: continue
            for (i in 0 until arr.length()) {
                val url = arr.optJSONObject(i)?.optString("url") ?: continue
                pattern.find(url)?.groupValues?.get(1)?.let { return it }
            }
        }
        return null
    }

    private suspend fun getOrFetchPlayerId(httpClient: OkHttpClient, playerResponse: JSONObject?): String? {
        if (playerResponse != null) {
            extractPlayerId(playerResponse)?.let {
                cachedGlobalPlayerId = it
                return it
            }
        }
        cachedGlobalPlayerId?.let { return it }
        return runCatching {
            val text = fetchText(httpClient, "https://www.youtube.com/iframe_api")
            Regex("""/s/player/([a-zA-Z0-9_-]+)/""").find(text)?.groupValues?.get(1)?.also {
                cachedGlobalPlayerId = it
            }
        }.getOrNull()
    }

    suspend fun extractPlaybackCandidates(
        httpClient: OkHttpClient,
        streamingData: JSONObject?,
        playerResponse: JSONObject?
    ): List<PlaybackSource> {
        if (streamingData == null) return emptyList()
        val ttl = streamingData.optString("expiresInSeconds").toLongOrNull()
        val responseExpiry = if (ttl != null && ttl > 0) System.currentTimeMillis() + ttl * 1000L else null

        var effectivePlayerId = playerResponse?.let { extractPlayerId(it) }
        var playerCacheEntry: CipheredPlayerCache? = null

        suspend fun resolveUrl(fmt: JSONObject): String? {
            val directUrl = fmt.optString("url").takeIf { it.isNotBlank() }
            if (directUrl != null && directUrl.startsWith("https://")) {
                val parsed = directUrl.toHttpUrlOrNull() ?: return null
                if (parsed.queryParameter("n") == null) return directUrl
            }
            val cipherRaw = fmt.optString("signatureCipher").takeIf { it.isNotBlank() }
                ?: fmt.optString("cipher").takeIf { it.isNotBlank() }
            val parsedCipher = if (directUrl == null && cipherRaw != null) parseSignatureCipher(cipherRaw) else null
            val rawUri = directUrl ?: parsedCipher?.url ?: return null
            val httpUrl = rawUri.toHttpUrlOrNull() ?: return null
            if (!httpUrl.isHttps) return null

            val nParam = httpUrl.queryParameter("n")
            if (parsedCipher?.s == null && nParam == null) return rawUri

            val isCiphered = parsedCipher?.s != null
            if (effectivePlayerId == null) {
                effectivePlayerId = getOrFetchPlayerId(httpClient, playerResponse)
            }
            val pid = effectivePlayerId ?: return if (isCiphered) null else rawUri
            val cache = playerCacheEntry ?: runCatching {
                loadPlayerCache(httpClient, pid).also { playerCacheEntry = it }
            }.getOrNull() ?: return if (isCiphered) null else rawUri

            val builder = httpUrl.newBuilder()
            if (isCiphered) {
                val ops = cache.sigOps ?: return null
                val signature = applySigOps(parsedCipher!!.s!!, ops)
                if (signature.isEmpty()) return null
                builder.setQueryParameter(parsedCipher.sp, signature)
            }
            if (nParam != null) {
                val solved = runCatching { solveNParam(nParam, cache.nFnParam, cache.nFnBody) }.getOrNull()
                if (solved != null) {
                    builder.setQueryParameter("n", solved)
                } else if (isCiphered) {
                    return null
                }
            }
            return builder.build().toString()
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
                contentLength = fmt?.optString("contentLength")?.takeIf { it.isNotBlank() }
            )
        }

        val candidates = mutableListOf<PlaybackSource>()

        val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
        if (hlsUrl != null && hlsUrl.toHttpUrlOrNull()?.isHttps == true) {
            candidates.add(
                buildMetadata(hlsUrl, null).copy(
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

        return candidates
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
