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
        val sigJsSnippet: String?,
        val sigParam: String?,
        val sigBody: String?,
        val nFnParam: String?,
        val nFnBody: String?,
        val nPrelude: String?,
        val sts: Int? = null
    )

    private val cacheMutex = Mutex()
    private val playerCache = object : LinkedHashMap<String, CipheredPlayerCache>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CipheredPlayerCache>?): Boolean = size > 8
    }

    private val nSolutionMutex = Mutex()
    private val nSolutionCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
    }

    @Volatile
    private var cachedGlobalPlayerId: String? = null

    private const val WEB_USER_AGENT = InnerTubeConstants.WATCH_WEB_USER_AGENT

    private const val RHINO_GLOBAL_SHIM =
        "var window=this,self=this,globalThis=this,navigator={userAgent:'Mozilla/5.0',language:'en-US'},document={cookie:''},location={href:'https://www.youtube.com/',hostname:'www.youtube.com',protocol:'https:'};"

    private val JS_BUILTINS = setOf(
        "Array", "Boolean", "Date", "Error", "EvalError", "Function", "Infinity", "JSON", "Math",
        "NaN", "Number", "Object", "RangeError", "ReferenceError", "RegExp", "String", "SyntaxError",
        "TypeError", "URIError", "decodeURI", "decodeURIComponent", "encodeURI", "encodeURIComponent",
        "escape", "eval", "isFinite", "isNaN", "parseFloat", "parseInt", "undefined", "unescape",
        "arguments", "this", "window", "self", "globalThis", "navigator", "document", "location",
        "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
        "return", "try", "catch", "finally", "throw", "var", "let", "const", "function", "new",
        "typeof", "instanceof", "void", "delete", "in", "of", "true", "false", "null", "length",
        "split", "join", "reverse", "splice", "slice", "push", "pop", "shift", "unshift", "indexOf",
        "lastIndexOf", "charAt", "charCodeAt", "fromCharCode", "replace", "match", "test", "toString",
        "valueOf", "concat", "map", "filter", "reduce", "forEach", "some", "every", "floor", "ceil",
        "round", "abs", "pow", "min", "max", "imul", "setTimeout", "clearTimeout", "console"
    )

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
        val helperBodyMatch = Regex("""(?:var|let|const)?\s*$escapedHelper\s*=\s*\{([\s\S]+?)\}\s*;""").find(js)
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

    private fun extractSigFallback(js: String): Triple<String, String, String>? {
        val candidates = listOf(
            Regex("""\b([a-zA-Z0-9_$]{2,})\s*=\s*function\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{[^}]*\.split\s*\(\s*""\s*\)[^}]*\.join\s*\(\s*""\s*\)"""),
            Regex("""function\s+([a-zA-Z0-9_$]{2,})\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{[^}]*\.split\s*\(\s*""\s*\)[^}]*\.join\s*\(\s*""\s*\)"""),
            Regex("""\b[a-z]\.set\([^,]+,\s*encodeURIComponent\(\s*([a-zA-Z0-9_$]{2,})\(""")
        )
        for (pat in candidates) {
            val m = pat.find(js) ?: continue
            val fnName = m.groupValues[1]
            val fnDef = findNamedFunction(js, fnName) ?: continue
            val prelude = buildDependencyPrelude(js, fnDef.second)
            return Triple(fnDef.first, fnDef.second, prelude)
        }
        return null
    }

    private fun findBalancedDelimited(js: String, openIdx: Int, openChar: Char, closeChar: Char): String? {
        if (openIdx < 0 || openIdx >= js.length || js[openIdx] != openChar) return null
        var depth = 0
        var i = openIdx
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
                openChar -> depth++
                closeChar -> {
                    depth--
                    if (depth == 0) {
                        return js.substring(openIdx + 1, i)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun findBalancedBraceBody(js: String, openBraceIdx: Int): String? =
        findBalancedDelimited(js, openBraceIdx, '{', '}')

    private fun findNamedFunction(js: String, fnName: String): Pair<String, String>? {
        val escapedName = Regex.escape(fnName)
        val headerRegexes = listOf(
            Regex("""(?:var|let|const)?\s*$escapedName\s*=\s*function\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{"""),
            Regex("""function\s+$escapedName\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{""")
        )
        for (regex in headerRegexes) {
            val match = regex.find(js) ?: continue
            val param = match.groupValues[1]
            val body = findBalancedBraceBody(js, match.range.last) ?: continue
            return param to body
        }
        return null
    }

    private fun resolveArrayMappedFunction(js: String, arrayName: String, index: Int): String? {
        val escaped = Regex.escape(arrayName)
        val decl = Regex("""(?:var|let|const)\s+$escaped\s*=\s*\[""").find(js) ?: return null
        val content = findBalancedDelimited(js, decl.range.last, '[', ']') ?: return null
        val elements = content.split(',').map { it.trim() }
        val candidate = elements.getOrNull(index) ?: return null
        return candidate.takeIf { Regex("""^[a-zA-Z_$][a-zA-Z0-9_$]*$""").matches(it) }
    }

    private fun extractNFn(js: String): Pair<String, String>? {
        // 1. Direct & array-mapped call sites in base.js
        val directPatterns = listOf(
            Regex("""\.get\("n"\)\)&&\(b=([a-zA-Z0-9_$]+)\([a-zA-Z0-9_$]+\)"""),
            Regex("""[a-z]=([a-zA-Z0-9_$]+)\([a-z]\);[^;]*enhanced_except"""),
            Regex("""var\s+[a-z]="nn"\[\+[^\]]+\][^;]*;\s*[a-zA-Z0-9_$]+\([a-z]\)[^;]*;\s*[a-z]=[a-z]\.[a-z]\[[a-z]\]\|\|null\)\s*&&\s*\([a-z]=([a-zA-Z0-9_$]+)\([a-z]\)""")
        )
        for (pat in directPatterns) {
            val fnName = pat.find(js)?.groupValues?.get(1) ?: continue
            findNamedFunction(js, fnName)?.let { return it }
        }

        // 2. Modern 2025/2026 array-dispatched n-challenge: e.g. c=SDa[0](c)
        val arrayDispatchPatterns = listOf(
            Regex("""\.get\("n"\)\)&&\([a-z]=([a-zA-Z0-9_$]+)\[(\d+)\]\([a-z]\)"""),
            Regex(""""nn"\[\+[^\]]+\][\s\S]{0,120}?([a-zA-Z0-9_$]+)\[(\d+)\]\([a-z]\)""")
        )
        for (pat in arrayDispatchPatterns) {
            val match = pat.find(js) ?: continue
            val arrName = match.groupValues[1]
            val idx = match.groupValues[2].toIntOrNull() ?: continue
            val resolvedName = resolveArrayMappedFunction(js, arrName, idx)
            if (resolvedName != null) {
                findNamedFunction(js, resolvedName)?.let { return it }
            }
        }

        // 3. Structural fallback: walk backward from enhanced_except_ error guard inside base.js
        val eeIdx = js.indexOf("enhanced_except_")
        if (eeIdx > 0) {
            val windowStart = (eeIdx - 12_000).coerceAtLeast(0)
            val window = js.substring(windowStart, eeIdx)
            val fnHeaderMatches = Regex("""(?:(?:var|let|const)\s+([a-zA-Z0-9_$]{1,6})\s*=\s*function|function\s+([a-zA-Z0-9_$]{1,6}))\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{""")
                .findAll(window)
                .toList()
            for (m in fnHeaderMatches.asReversed()) {
                val absBraceIdx = windowStart + m.range.last
                val body = findBalancedBraceBody(js, absBraceIdx) ?: continue
                if (body.contains("enhanced_except_") && body.contains(".split(")) {
                    val param = m.groupValues[3]
                    return param to body
                }
            }
        }
        return null
    }

    private fun extractStatementEnd(js: String, startIdx: Int): Int? {
        var i = startIdx
        var paren = 0
        var brace = 0
        var bracket = 0
        var quote: Char? = null
        var escaped = false
        val limit = minOf(js.length, startIdx + 120_000)
        while (i < limit) {
            val ch = js[i]
            if (quote != null) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) quote = null
                i++
                continue
            }
            when (ch) {
                '\'', '"', '`' -> quote = ch
                '(' -> paren++
                ')' -> if (paren > 0) paren--
                '{' -> brace++
                '}' -> {
                    if (brace > 0) brace--
                    if (paren == 0 && brace == 0 && bracket == 0 && js.getOrNull(i + 1) != ';') {
                        return i + 1
                    }
                }
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                ';' -> if (paren == 0 && brace == 0 && bracket == 0) return i + 1
            }
            i++
        }
        return null
    }

    private fun buildDependencyPrelude(js: String, initialBody: String): String {
        val visited = LinkedHashSet<String>()
        val declarations = mutableListOf<String>()
        var totalChars = 0
        val maxPreludeChars = 180_000

        // Extract top-level lookup string split table if present near the start of the player bundle
        Regex("""(?:var|let|const)\s+([a-zA-Z0-9_$]{1,4})\s*=\s*"[^"]{200,}"\.split\("[^"]{1,4}"\)\s*;""")
            .find(js.take(minOf(js.length, 250_000)))
            ?.let { splitTable ->
                val name = splitTable.groupValues[1]
                visited.add(name)
                declarations.add(splitTable.value)
                totalChars += splitTable.value.length
            }

        val queue = ArrayDeque<String>()
        val idRegex = Regex("""\b([a-zA-Z_$][a-zA-Z0-9_$]{1,12})\b""")
        fun enqueueIds(source: String) {
            for (m in idRegex.findAll(source)) {
                val id = m.groupValues[1]
                if (id !in JS_BUILTINS && id !in visited && id.length <= 12) {
                    queue.add(id)
                }
            }
        }
        enqueueIds(initialBody)

        var depthBudget = 0
        while (queue.isNotEmpty() && depthBudget < 60 && totalChars < maxPreludeChars) {
            val id = queue.removeFirst()
            if (!visited.add(id)) continue
            val esc = Regex.escape(id)
            val declPattern = Regex("""(?:^|[;,\n])\s*(?:(?:var|let|const)\s+$esc\s*=\s*|function\s+$esc\s*\()""")
            val match = declPattern.find(js) ?: continue
            val declStart = match.range.first + (if (js[match.range.first] in charArrayOf(';', ',', '\n')) 1 else 0)
            var trimmedStart = declStart
            while (trimmedStart < js.length && js[trimmedStart].isWhitespace()) {
                trimmedStart++
            }
            val stmtEnd = extractStatementEnd(js, trimmedStart) ?: continue
            val stmt = js.substring(trimmedStart, stmtEnd).trim().let {
                if (it.endsWith(";")) it else "$it;"
            }
            if (stmt.length > 80_000 || totalChars + stmt.length > maxPreludeChars) continue
            // Ensure var declaration if statement starts with `id=...` without var/function
            val normalized = if (!stmt.startsWith("var ") && !stmt.startsWith("let ") &&
                !stmt.startsWith("const ") && !stmt.startsWith("function ")
            ) {
                "var $stmt"
            } else {
                stmt
            }
            declarations.add(normalized)
            totalChars += normalized.length
            depthBudget++
            enqueueIds(normalized)
        }
        return declarations.joinToString("\n")
    }

    private suspend fun loadPlayerCache(httpClient: OkHttpClient, playerId: String): CipheredPlayerCache {
        cacheMutex.withLock {
            playerCache[playerId]?.let { return it }
        }
        val js = fetchText(httpClient, "https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js")
        val sigOps = runCatching { extractSigOps(js) }.getOrNull()
        val sigFallback = if (sigOps == null) runCatching { extractSigFallback(js) }.getOrNull() else null
        val nFn = extractNFn(js)
        val nPrelude = nFn?.second?.let { runCatching { buildDependencyPrelude(js, it) }.getOrNull() }
        val sts = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})""").find(js)?.groupValues?.get(1)?.toIntOrNull()
        if (sigOps == null && sigFallback == null && nFn == null && sts == null) {
            throw IllegalStateException("The player challenge format is unsupported.")
        }
        val entry = CipheredPlayerCache(
            sigOps = sigOps,
            sigJsSnippet = sigFallback?.third,
            sigParam = sigFallback?.first,
            sigBody = sigFallback?.second,
            nFnParam = nFn?.first,
            nFnBody = nFn?.second,
            nPrelude = nPrelude,
            sts = sts
        )
        cacheMutex.withLock {
            playerCache[playerId] = entry
        }
        return entry
    }

    suspend fun getSignatureTimestamp(
        httpClient: OkHttpClient,
        playerIdHint: String? = null
    ): Int? {
        val pid = playerIdHint ?: getOrFetchPlayerId(httpClient, null) ?: return null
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

    private fun evaluateRhinoTransform(
        input: String,
        paramName: String,
        fnBody: String,
        prelude: String?
    ): String {
        val rhino = RhinoContext.enter()
        return try {
            rhino.optimizationLevel = -1
            val scope = rhino.initStandardObjects()
            val script = buildString {
                append("(function(){")
                append(RHINO_GLOBAL_SHIM)
                if (!prelude.isNullOrBlank()) {
                    append('\n').append(prelude).append('\n')
                }
                append("return (function(").append(paramName).append("){")
                append(fnBody)
                append("})(").append(JSONObject.quote(input)).append(");")
                append("})();")
            }
            rhino.evaluateString(scope, script, "yt-challenge-solver", 1, null)?.toString() ?: ""
        } finally {
            RhinoContext.exit()
        }
    }

    private suspend fun solveNParam(
        playerId: String,
        n: String,
        cache: CipheredPlayerCache
    ): String {
        val body = cache.nFnBody
        if (body.isNullOrBlank()) throw IllegalStateException("The n challenge could not be resolved.")
        val cacheKey = "$playerId:$n"
        nSolutionMutex.withLock {
            nSolutionCache[cacheKey]?.let { return it }
        }
        val param = cache.nFnParam?.takeIf { it.isNotBlank() } ?: "a"
        val result = evaluateRhinoTransform(n, param, body, cache.nPrelude)
        if (result.isBlank() || result.startsWith("enhanced_except_")) {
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
        playerResponse: JSONObject?,
        playerIdHint: String? = null,
        poToken: String? = null
    ): List<PlaybackSource> {
        if (streamingData == null) return emptyList()
        val ttl = streamingData.optString("expiresInSeconds").toLongOrNull()
        val responseExpiry = if (ttl != null && ttl > 0) System.currentTimeMillis() + ttl * 1000L else null

        var effectivePlayerId = playerResponse?.let { extractPlayerId(it) } ?: playerIdHint
        var playerCacheEntry: CipheredPlayerCache? = null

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
                effectivePlayerId = getOrFetchPlayerId(httpClient, playerResponse)
            }
            val pid = effectivePlayerId ?: return if (isCiphered) null else attachPoToken(rawUri)
            val cache = playerCacheEntry ?: runCatching {
                loadPlayerCache(httpClient, pid).also { playerCacheEntry = it }
            }.getOrNull() ?: return if (isCiphered) null else attachPoToken(rawUri)

            val builder = httpUrl.newBuilder()
            if (isCiphered) {
                val signature = when {
                    cache.sigOps != null -> applySigOps(parsedCipher!!.s!!, cache.sigOps)
                    cache.sigBody != null && cache.sigParam != null -> runCatching {
                        evaluateRhinoTransform(parsedCipher!!.s!!, cache.sigParam, cache.sigBody, cache.sigJsSnippet)
                    }.getOrNull().orEmpty()
                    else -> ""
                }
                if (signature.isEmpty()) return null
                builder.setQueryParameter(parsedCipher!!.sp, signature)
            }
            if (nParam != null) {
                val solved = runCatching { solveNParam(pid, nParam, cache) }.getOrNull()
                if (solved != null) {
                    builder.setQueryParameter("n", solved)
                } else if (isCiphered) {
                    return null
                }
            }
            if (!poToken.isNullOrBlank() && httpUrl.queryParameter("pot") == null) {
                builder.setQueryParameter("pot", poToken)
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
                buildMetadata(attachPoToken(hlsUrl), null).copy(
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
