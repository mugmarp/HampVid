package com.hamp.vid.data.innertube

import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.CancellationException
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
import org.mozilla.javascript.ContextFactory as RhinoContextFactory
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.net.URLDecoder
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object CipherDecipherer {

    private enum class SigOpType { SWAP, REVERSE, SPLICE }
    private data class SigOperation(val op: SigOpType, val arg: Int)

    private data class TopLevelStatement(
        val pos: Int,
        val text: String
    )

    private data class LookupTableInfo(
        val varName: String,
        val values: List<String>,
        val statement: String
    )

    private data class ModernSigSolver(
        val fnName: String,
        val arg1: Int,
        val arg2: Int,
        val prelude: String
    )

    private data class ModernNSolver(
        val fnName: String,
        val arg1: Int,
        val arg2: Int,
        val prelude: String
    )

    private data class CipheredPlayerCache(
        val sigOps: List<SigOperation>?,
        val modernSig: ModernSigSolver?,
        val sigJsSnippet: String?,
        val sigParam: String?,
        val sigBody: String?,
        val modernN: ModernNSolver?,
        val nFnParam: String?,
        val nFnBody: String?,
        val nPrelude: String?,
        val sts: Int? = null
    )

    private val cacheMutex = Mutex()
    private val playerCache = object : LinkedHashMap<String, CipheredPlayerCache>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CipheredPlayerCache>?): Boolean = size > 8
    }

    private val playerIdMutex = Mutex()
    private val playerJsLocks = ConcurrentHashMap<String, Mutex>()
    private val playerJsCache = object : LinkedHashMap<String, SoftReference<String>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SoftReference<String>>?): Boolean = size > 2
    }
    private val stsCache = ConcurrentHashMap<String, Int>()
    private val STS_VALUE_REGEX = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5,9})""")

    private val nSolutionMutex = Mutex()
    private val nSolutionCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
    }

    @Volatile
    private var cachedGlobalPlayerId: String? = null

    @Volatile
    private var scriptDiskCacheDir: File? = null

    fun initDiskCache(baseCacheDir: File?) {
        if (baseCacheDir == null) return
        runCatching {
            val dir = File(baseCacheDir, "player_js")
            if (dir.exists() || dir.mkdirs()) {
                scriptDiskCacheDir = dir
            }
        }
    }

    private class RhinoExecutionLimitError(message: String) : Error(message)

    private class TimedRhinoContextFactory(
        private val maxInstructions: Long = 3_000_000L,
        private val timeoutMs: Long = 3_000L
    ) : RhinoContextFactory() {
        private class TimedContext(factory: RhinoContextFactory) : RhinoContext(factory) {
            val startedAtMs: Long = System.currentTimeMillis()
            var instructions: Long = 0L
        }

        override fun makeContext(): RhinoContext = TimedContext(this).apply {
            isInterpretedMode = true
            languageVersion = RhinoContext.VERSION_ES6
            instructionObserverThreshold = 50_000
        }

        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            val timed = cx as? TimedContext ?: return
            timed.instructions += instructionCount
            if (timed.instructions > maxInstructions ||
                System.currentTimeMillis() - timed.startedAtMs > timeoutMs
            ) {
                throw RhinoExecutionLimitError("Cipher JS evaluation exceeded safety budget.")
            }
        }
    }

    private val timedRhinoFactory = TimedRhinoContextFactory()

    private const val WEB_USER_AGENT = InnerTubeConstants.WATCH_WEB_USER_AGENT

    private val PLAYER_ID_REGEX = Regex("""(?:\\/|/)s(?:\\/|/)player(?:\\/|/)([a-zA-Z0-9_-]+)(?:\\/|/)""")

    private const val RHINO_SAFE_SHIM =
        "var window=this,self=this,globalThis=this,g=this;" +
            "var console={log:function(){},warn:function(){},error:function(){}};" +
            "var setTimeout=function(){return 0;},clearTimeout=function(){};" +
            "var navigator={userAgent:'Mozilla/5.0',language:'en-US',platform:'Win32',languages:['en-US','en']};" +
            "var document={cookie:'',URL:'https://www.youtube.com/',domain:'www.youtube.com'};" +
            "var location={href:'https://www.youtube.com/',hostname:'www.youtube.com',protocol:'https:',origin:'https://www.youtube.com'};"

    private val JS_BUILTINS = setOf(
        "Array", "ArrayBuffer", "Boolean", "DataView", "Date", "Error", "EvalError", "Function",
        "Infinity", "Int8Array", "Int16Array", "Int32Array", "JSON", "Math", "NaN", "Number",
        "Object", "Promise", "RangeError", "ReferenceError", "RegExp", "Set", "Map", "String",
        "SyntaxError", "TextDecoder", "TextEncoder", "TypeError", "URIError", "Uint8Array",
        "Uint16Array", "Uint32Array", "atob", "btoa", "decodeURI", "decodeURIComponent",
        "encodeURI", "encodeURIComponent", "escape", "eval", "isFinite", "isNaN", "parseFloat",
        "parseInt", "undefined", "unescape", "arguments", "this", "window", "self", "globalThis",
        "g", "navigator", "document", "location", "setTimeout", "clearTimeout", "console",
        "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
        "return", "try", "catch", "finally", "throw", "var", "let", "const", "function", "new",
        "typeof", "instanceof", "void", "delete", "in", "of", "true", "false", "null", "length",
        "split", "join", "reverse", "splice", "slice", "push", "pop", "shift", "unshift", "indexOf",
        "lastIndexOf", "charAt", "charCodeAt", "fromCharCode", "replace", "match", "test", "toString",
        "valueOf", "concat", "map", "filter", "reduce", "forEach", "some", "every", "floor", "ceil",
        "round", "abs", "pow", "min", "max", "imul", "call", "apply", "bind", "prototype"
    )

    private suspend fun fetchText(httpClient: OkHttpClient, url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Fetch failed (${resp.code}) for $url")
            resp.body?.string() ?: ""
        }
    }

    private fun extractLookupTable(js: String): LookupTableInfo? {
        val head = js.take(minOf(js.length, 320_000))
        val pat = Regex("""([a-zA-Z_$][a-zA-Z0-9_$]{0,6})\s*=\s*(['"])((?:\\.|(?!\2).){40,})\2\.split\(\s*(['"])([^'"]{1,4})\4\s*\)""")
        for (m in pat.findAll(head)) {
            val varName = m.groupValues[1]
            val raw = m.groupValues[3]
            val delim = m.groupValues[5]
            val parts = raw.split(delim)
            if (parts.size >= 8 && ("signatureCipher" in parts || ("split" in parts && "undefined" in parts))) {
                val q1 = m.groupValues[2]
                val q2 = m.groupValues[4]
                return LookupTableInfo(
                    varName = varName,
                    values = parts,
                    statement = "var $varName=$q1$raw$q1.split($q2$delim$q2);"
                )
            }
        }
        return null
    }

    private fun isRegexStart(js: String, slashIdx: Int): Boolean {
        var j = slashIdx - 1
        while (j >= 0 && js[j].isWhitespace()) j--
        if (j < 0) return true
        val prev = js[j]
        if (prev in charArrayOf(
                '(', '[', '{', ',', ';', ':', '=', '!', '&', '|', '?', '+', '-', '*', '%', '^', '~', '<', '>'
            )
        ) {
            return true
        }
        if (prev == ')' || prev == ']' || prev == '}') {
            // Conservatively treat keyword/expression end as non-regex unless right after `;` or statement keyword.
            return false
        }
        // Check preceding keyword (return, throw, case, typeof, void, delete, in, of, else, do, new)
        val startWord = (j downTo maxOf(0, j - 10)).firstOrNull { idx ->
            !js[idx].isLetterOrDigit() && js[idx] != '_' && js[idx] != '$'
        }?.let { it + 1 } ?: maxOf(0, j - 10)
        val word = js.substring(startWord, j + 1)
        return word in setOf("return", "throw", "case", "typeof", "void", "delete", "in", "of", "else", "do", "new")
    }

    /**
     * Indexes top-level statements inside YouTube's outer `_yt_player` IIFE, respecting strings,
     * comments, and regex literals so nested locals never leak into dependency resolution.
     */
    private fun indexTopLevelStatements(js: String): Map<String, TopLevelStatement> {
        val map = LinkedHashMap<String, TopLevelStatement>(2048)
        var i = 0
        // Enter the outer wrapper `(function(g){` if present at start of bundle.
        val headSlice = js.take(minOf(js.length, 400))
        val outerFnMatch = Regex("""(?:var\s+_yt_player\s*=\s*\{\}\s*;?\s*)?\(\s*function\s*\([^)]*\)\s*\{""").find(headSlice)
        if (outerFnMatch != null) {
            i = outerFnMatch.range.last + 1
        }

        var brace = 0
        var paren = 0
        var bracket = 0
        var stmtStart = i
        val varAssignPat = Regex("""^(?:var|let|const)\s+([a-zA-Z_$][a-zA-Z0-9_$]*)\s*=""")
        val bareAssignPat = Regex("""^(g\.[a-zA-Z0-9_$]+|[a-zA-Z_$][a-zA-Z0-9_$]*)\s*=""")
        val fnDeclPat = Regex("""^function\s+([a-zA-Z_$][a-zA-Z0-9_$]*)\s*\(""")
        val initializedVarPat = Regex("""(?:^var\s+|^let\s+|^const\s+|,)([a-zA-Z_$][a-zA-Z0-9_$]*)\s*=""")

        fun recordStatement(start: Int, endExclusive: Int) {
            var s = start
            while (s < endExclusive && (js[s].isWhitespace() || js[s] == ';')) s++
            if (s >= endExclusive) return
            val rawStmt = js.substring(s, endExclusive).trim()
            if (rawStmt.isEmpty()) return
            val normalized = if (rawStmt.endsWith(";")) rawStmt else "$rawStmt;"
            val stmt = TopLevelStatement(s, normalized)

            fnDeclPat.find(rawStmt)?.let { m ->
                map.putIfAbsent(m.groupValues[1], stmt)
                return
            }
            if (rawStmt.startsWith("var ") || rawStmt.startsWith("let ") || rawStmt.startsWith("const ")) {
                varAssignPat.find(rawStmt)?.let { m ->
                    map.putIfAbsent(m.groupValues[1], stmt)
                }
                // Index ONLY initialized bindings inside `var a,b=1,c=2;` so uninitialized forward
                // declarations like `var aa,ba,Ag,Cd,Dd;` never shadow actual definitions later.
                val headPart = extractDepthZeroHeader(rawStmt)
                for (m in initializedVarPat.findAll(headPart)) {
                    map.putIfAbsent(m.groupValues[1], stmt)
                }
                return
            }
            bareAssignPat.find(rawStmt)?.let { m ->
                map.putIfAbsent(m.groupValues[1], stmt)
            }
        }

        while (i < js.length) {
            val ch = js[i]
            when (ch) {
                '\'', '"', '`' -> {
                    val q = ch
                    i++
                    while (i < js.length) {
                        val c = js[i]
                        if (c == '\\') {
                            i += 2
                        } else if (c == q) {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                    continue
                }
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
                    } else if (isRegexStart(js, i)) {
                        i++
                        var inClass = false
                        while (i < js.length) {
                            val rc = js[i]
                            if (rc == '\\') {
                                i += 2
                            } else if (rc == '[') {
                                inClass = true
                                i++
                            } else if (rc == ']') {
                                inClass = false
                                i++
                            } else if (rc == '/' && !inClass) {
                                i++
                                while (i < js.length && js[i].isLetter()) i++
                                break
                            } else if (rc == '\n' || rc == '\r') {
                                break
                            } else {
                                i++
                            }
                        }
                        continue
                    }
                }
                '(' -> paren++
                ')' -> if (paren > 0) paren--
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                '{' -> brace++
                '}' -> {
                    if (brace > 0) {
                        brace--
                        if (brace == 0 && paren == 0 && bracket == 0) {
                            // End of block / IIFE or function assignment if followed by ';' or statement start
                            val peek = js.getOrNull(i + 1)
                            if (peek == ';' || peek == '\n') {
                                val endIdx = if (peek == ';') i + 2 else i + 1
                                recordStatement(stmtStart, endIdx)
                                stmtStart = endIdx
                                i = endIdx
                                continue
                            }
                        }
                    } else if (paren == 0 && bracket == 0) {
                        // Exiting outer `(function(g){ ... })`
                        recordStatement(stmtStart, i)
                        break
                    }
                }
                ';' -> {
                    if (brace == 0 && paren == 0 && bracket == 0) {
                        recordStatement(stmtStart, i + 1)
                        stmtStart = i + 1
                    }
                }
            }
            i++
        }
        return map
    }

    private fun extractDepthZeroHeader(stmt: String): String {
        val sb = StringBuilder(minOf(stmt.length, 512))
        var b = 0
        var p = 0
        var br = 0
        var q: Char? = null
        var esc = false
        for (idx in stmt.indices) {
            val ch = stmt[idx]
            if (q != null) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == q) q = null
                continue
            }
            when (ch) {
                '\'', '"', '`' -> q = ch
                '{' -> b++
                '}' -> if (b > 0) b--
                '(' -> p++
                ')' -> if (p > 0) p--
                '[' -> br++
                ']' -> if (br > 0) br--
                else -> if (b == 0 && p == 0 && br == 0) sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun stripLiteralsAndCommentsForIdentScan(code: String): String {
        val sb = StringBuilder(code.length)
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            when (ch) {
                '\'', '"', '`' -> {
                    sb.append(' ')
                    val q = ch
                    i++
                    while (i < code.length) {
                        val c = code[i]
                        if (c == '\\') i += 2
                        else if (c == q) { i++; break }
                        else i++
                    }
                }
                '/' -> {
                    val next = code.getOrNull(i + 1)
                    if (next == '/') {
                        val nl = code.indexOf('\n', i + 2)
                        i = if (nl == -1) code.length else nl + 1
                        sb.append(' ')
                    } else if (next == '*') {
                        val end = code.indexOf("*/", i + 2)
                        i = if (end == -1) code.length else end + 2
                        sb.append(' ')
                    } else if (isRegexStart(code, i)) {
                        sb.append(' ')
                        i++
                        var inClass = false
                        while (i < code.length) {
                            val rc = code[i]
                            if (rc == '\\') i += 2
                            else if (rc == '[') { inClass = true; i++ }
                            else if (rc == ']') { inClass = false; i++ }
                            else if (rc == '/' && !inClass) {
                                i++
                                while (i < code.length && code[i].isLetter()) i++
                                break
                            } else if (rc == '\n' || rc == '\r') break
                            else i++
                        }
                    } else {
                        sb.append(ch)
                        i++
                    }
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun extractLocalBindingNames(cleanedCode: String): Set<String> {
        val locals = HashSet<String>()
        // Function parameters: function(...) { ... } and catch(e)
        val paramPat = Regex("""(?:function(?:\s+[a-zA-Z_$][a-zA-Z0-9_$]*)?|catch)\s*\(([^)]*)\)""")
        for (m in paramPat.findAll(cleanedCode)) {
            for (rawP in m.groupValues[1].split(',')) {
                val p = rawP.trim().substringBefore('=').trim()
                if (p.isNotEmpty() && p.all { it.isLetterOrDigit() || it == '_' || it == '$' }) {
                    locals.add(p)
                }
            }
        }
        // Local var/let/const declarations INSIDE function bodies (brace depth >= 1)
        var brace = 0
        var i = 0
        val declKw = Regex("""^(?:var|let|const)(?![a-zA-Z0-9_$])""")
        val namePat = Regex("""^([a-zA-Z_$][a-zA-Z0-9_$]*)""")
        while (i < cleanedCode.length) {
            val ch = cleanedCode[i]
            if (ch == '{') {
                brace++
                i++
                continue
            }
            if (ch == '}') {
                if (brace > 0) brace--
                i++
                continue
            }
            if (brace > 0 && (i == 0 || (!cleanedCode[i - 1].isLetterOrDigit() && cleanedCode[i - 1] != '_' && cleanedCode[i - 1] != '$'))) {
                val kw = declKw.find(cleanedCode, i)
                if (kw != null && kw.range.first == i) {
                    var j = kw.range.last + 1
                    var depthP = 0
                    var depthB = 0
                    var depthBr = 0
                    var expectName = true
                    while (j < cleanedCode.length) {
                        val c = cleanedCode[j]
                        when {
                            c == '(' -> { depthP++; j++ }
                            c == ')' -> { if (depthP > 0) depthP--; j++ }
                            c == '{' -> { depthB++; j++ }
                            c == '}' -> {
                                if (depthB > 0) { depthB--; j++ }
                                else break
                            }
                            c == '[' -> { depthBr++; j++ }
                            c == ']' -> { if (depthBr > 0) depthBr--; j++ }
                            c == ';' && depthP == 0 && depthB == 0 && depthBr == 0 -> { j++; break }
                            c == ',' && depthP == 0 && depthB == 0 && depthBr == 0 -> { expectName = true; j++ }
                            expectName && depthP == 0 && depthB == 0 && depthBr == 0 && !c.isWhitespace() -> {
                                val nm = namePat.find(cleanedCode, j)
                                if (nm != null && nm.range.first == j) {
                                    locals.add(nm.groupValues[1])
                                    j = nm.range.last + 1
                                } else {
                                    j++
                                }
                                expectName = false
                            }
                            else -> j++
                        }
                    }
                    i = j
                    continue
                }
            }
            i++
        }
        return locals
    }

    private fun buildPreludeFromIndex(
        index: Map<String, TopLevelStatement>,
        lookupTable: LookupTableInfo?,
        rootNames: List<String>,
        extraSnippets: List<String> = emptyList(),
        seedText: String? = null,
        maxChars: Int = 450_000
    ): String {
        val collected = LinkedHashMap<Int, String>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        var totalChars = 0

        lookupTable?.let {
            visited.add(it.varName)
        }

        val freeIdentRegex =
            Regex("""(?<![a-zA-Z0-9_$.])(g\.[a-zA-Z0-9_$]{1,16}|[a-zA-Z_$][a-zA-Z0-9_$]{0,16})(?![a-zA-Z0-9_$])""")

        fun enqueueFrom(text: String) {
            val cleaned = stripLiteralsAndCommentsForIdentScan(text)
            val locals = extractLocalBindingNames(cleaned)
            for (m in freeIdentRegex.findAll(cleaned)) {
                val id = m.groupValues[1]
                if (id in JS_BUILTINS || id in locals || id in visited) continue
                // Skip object property keys `{ foo: bar }`
                var after = m.range.last + 1
                while (after < cleaned.length && cleaned[after].isWhitespace()) after++
                if (after < cleaned.length && cleaned[after] == ':') continue
                queue.add(id)
            }
        }

        for (root in rootNames) queue.add(root)
        seedText?.let(::enqueueFrom)
        for (extra in extraSnippets) enqueueFrom(extra)

        var limit = 0
        while (queue.isNotEmpty() && limit < 1500 && totalChars < maxChars) {
            val id = queue.removeFirst()
            if (!visited.add(id)) continue
            val stmt = index[id] ?: continue
            if (stmt.text.length > 100_000 || totalChars + stmt.text.length > maxChars) continue
            val existing = collected[stmt.pos]
            if (existing == null) {
                val emitted = if (!stmt.text.startsWith("var ") &&
                    !stmt.text.startsWith("let ") &&
                    !stmt.text.startsWith("const ") &&
                    !stmt.text.startsWith("function ") &&
                    !stmt.text.startsWith("g.")
                ) {
                    "var ${stmt.text}"
                } else {
                    stmt.text
                }
                collected[stmt.pos] = emitted
                totalChars += emitted.length
                limit++
                enqueueFrom(emitted)
            }
        }

        return buildString {
            lookupTable?.let {
                append(it.statement).append('\n')
            }
            for (pos in collected.keys.sorted()) {
                append(collected[pos]).append('\n')
            }
            for (extra in extraSnippets) {
                append(extra).append('\n')
            }
        }
    }

    private fun findGuardStatements(
        js: String,
        bodyOrStmt: String,
        index: Map<String, TopLevelStatement>
    ): List<String> {
        val out = mutableListOf<String>()
        val guardRegex = Regex("""typeof\s+([a-zA-Z_$][a-zA-Z0-9_$]*)\s*===\s*(?:"undefined"|'undefined'|[a-zA-Z_$][a-zA-Z0-9_$]*\[\d+\])""")
        for (m in guardRegex.findAll(bodyOrStmt)) {
            val guardVar = m.groupValues[1]
            if (guardVar in JS_BUILTINS) continue
            val indexed = index[guardVar]?.text
            if (indexed != null && indexed.length < 256) {
                val normalized = if (indexed.startsWith("var ")) indexed else "var $indexed"
                out.add(normalized)
            } else {
                val rawMatch = Regex("""(?:^|[;,\n])\s*(?:var\s+)?${Regex.escape(guardVar)}\s*=\s*(-?\d+)\s*;""").find(js)
                if (rawMatch != null) {
                    out.add("var $guardVar=${rawMatch.groupValues[1]};")
                } else {
                    out.add("var $guardVar=1;")
                }
            }
        }
        return out
    }

    private fun extractModernSigFn(
        js: String,
        index: Map<String, TopLevelStatement>,
        lookupTable: LookupTableInfo?
    ): ModernSigSolver? {
        val alrPat = Regex("""\.set\(\s*"alr"\s*,\s*"yes"\s*\)\s*;""")
        val callPat = Regex("""[a-zA-Z_$][a-zA-Z0-9_$]*\s*&&\s*\(\s*[a-zA-Z_$][a-zA-Z0-9_$]*\s*=\s*([a-zA-Z_$][a-zA-Z0-9_$]{1,12})\s*\(\s*(\d+)\s*,\s*(\d+)\s*,""")
        for (alr in alrPat.findAll(js)) {
            val windowEnd = minOf(js.length, alr.range.last + 700)
            val window = js.substring(alr.range.last, windowEnd)
            val m = callPat.find(window) ?: continue
            val fnName = m.groupValues[1]
            val arg1 = m.groupValues[2].toIntOrNull() ?: continue
            val arg2 = m.groupValues[3].toIntOrNull() ?: continue
            val fnStmt = index[fnName]?.text ?: continue
            val guards = findGuardStatements(js, fnStmt, index)
            val prelude = buildPreludeFromIndex(
                index = index,
                lookupTable = lookupTable,
                rootNames = listOf(fnName),
                extraSnippets = guards
            )
            return ModernSigSolver(fnName, arg1, arg2, prelude)
        }
        return null
    }

    private fun extractModernNFn(
        js: String,
        index: Map<String, TopLevelStatement>,
        lookupTable: LookupTableInfo?
    ): ModernNSolver? {
        if (lookupTable != null) {
            val tbl = Regex.escape(lookupTable.varName)
            val litOrXor = """(?:(\d+)|[a-zA-Z_$][a-zA-Z0-9_$]*\^(\d+)|(\d+)\^[a-zA-Z_$][a-zA-Z0-9_$]*)"""
            val xorOnly = """(?:[a-zA-Z_$][a-zA-Z0-9_$]*\^(\d+)|(\d+)\^[a-zA-Z_$][a-zA-Z0-9_$]*)"""
            val xorPat = Regex(
                """([a-zA-Z_$][a-zA-Z0-9_$]{1,12})\(\s*$litOrXor\s*,\s*$litOrXor\s*,\s*[a-zA-Z_$][a-zA-Z0-9_$]*\s*\)\s*[;,][^;]{0,80}?\[\s*$tbl\[\s*$xorOnly\s*\]\s*\]\s*\(\s*$tbl\[\s*$xorOnly\s*\]"""
            )
            for (m in xorPat.findAll(js)) {
                val fnName = m.groupValues[1]
                val lit1 = m.groupValues[2].toIntOrNull()
                val xor1 = (m.groupValues[3].ifEmpty { m.groupValues[4] }).toIntOrNull()
                val lit2 = m.groupValues[5].toIntOrNull()
                val xor2 = (m.groupValues[6].ifEmpty { m.groupValues[7] }).toIntOrNull()
                if (lit1 == null && xor1 == null) continue
                if (lit2 == null && xor2 == null) continue
                val c2 = (m.groupValues[8].ifEmpty { m.groupValues[9] }).toIntOrNull() ?: continue
                val c3 = (m.groupValues[10].ifEmpty { m.groupValues[11] }).toIntOrNull() ?: continue

                var solvedF: Int? = null
                val values = lookupTable.values
                for (setIdx in values.indices) {
                    if (values[setIdx] == "set") {
                        val candidateF = setIdx xor c2
                        if (values.getOrNull(candidateF xor c3) == "n") {
                            solvedF = candidateF
                            break
                        }
                    }
                }
                val f = solvedF ?: continue
                val arg1 = lit1 ?: (f xor xor1!!)
                val arg2 = lit2 ?: (f xor xor2!!)
                val fnStmt = index[fnName]?.text ?: continue
                val guards = findGuardStatements(js, fnStmt, index)
                val prelude = buildPreludeFromIndex(
                    index = index,
                    lookupTable = lookupTable,
                    rootNames = listOf(fnName),
                    extraSnippets = guards
                )
                return ModernNSolver(fnName, arg1, arg2, prelude)
            }
        }

        // Direct 3-argument call setting "n" without XOR indirection
        val direct3Pat = Regex(
            """([a-zA-Z_$][a-zA-Z0-9_$]{1,12})\(\s*(\d+)\s*,\s*(\d+)\s*,\s*[a-zA-Z_$][a-zA-Z0-9_$]*\s*\)\s*;[^;]{0,80}?\(\s*"n"\s*,"""
        )
        direct3Pat.find(js)?.let { m ->
            val fnName = m.groupValues[1]
            val arg1 = m.groupValues[2].toIntOrNull()
            val arg2 = m.groupValues[3].toIntOrNull()
            val fnStmt = index[fnName]?.text
            if (arg1 != null && arg2 != null && fnStmt != null) {
                val guards = findGuardStatements(js, fnStmt, index)
                val prelude = buildPreludeFromIndex(index, lookupTable, listOf(fnName), guards)
                return ModernNSolver(fnName, arg1, arg2, prelude)
            }
        }
        return null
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

    private fun extractSigFallback(
        js: String,
        index: Map<String, TopLevelStatement>,
        lookupTable: LookupTableInfo?
    ): Triple<String, String, String>? {
        val candidates = listOf(
            Regex("""\b([a-zA-Z0-9_$]{2,})\s*=\s*function\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{[^}]*\.split\s*\(\s*""\s*\)[^}]*\.join\s*\(\s*""\s*\)"""),
            Regex("""function\s+([a-zA-Z0-9_$]{2,})\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{[^}]*\.split\s*\(\s*""\s*\)[^}]*\.join\s*\(\s*""\s*\)"""),
            Regex("""\b[a-z]\.set\([^,]+,\s*encodeURIComponent\(\s*([a-zA-Z0-9_$]{2,})\(""")
        )
        for (pat in candidates) {
            val m = pat.find(js) ?: continue
            val fnName = m.groupValues[1]
            val fnDef = findNamedFunction(js, fnName) ?: continue
            val guards = findGuardStatements(js, fnDef.second, index)
            val prelude = buildPreludeFromIndex(index, lookupTable, listOf(fnName), guards)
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

    private fun findNamedFunction(js: String, fnName: String): Triple<String, String, String>? {
        val escapedName = Regex.escape(fnName)
        val headerRegexes = listOf(
            Regex("""(?:var|let|const)?\s*$escapedName\s*=\s*function\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{"""),
            Regex("""function\s+$escapedName\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{""")
        )
        for (regex in headerRegexes) {
            val match = regex.find(js) ?: continue
            val param = match.groupValues[1]
            val body = findBalancedBraceBody(js, match.range.last) ?: continue
            return Triple(fnName, param, body)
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

    private fun extractNFn(js: String): Triple<String?, String, String>? {
        val directPatterns = listOf(
            Regex("""\.get\("n"\)\)&&\(b=([a-zA-Z0-9_$]+)\([a-zA-Z0-9_$]+\)"""),
            Regex("""[a-z]=([a-zA-Z0-9_$]+)\([a-z]\);[^;]*enhanced_except"""),
            Regex("""var\s+[a-z]="nn"\[\+[^\]]+\][^;]*;\s*[a-zA-Z0-9_$]+\([a-z]\)[^;]*;\s*[a-z]=[a-z]\.[a-z]\[[a-z]\]\|\|null\)\s*&&\s*\([a-z]=([a-zA-Z0-9_$]+)\([a-z]\)""")
        )
        for (pat in directPatterns) {
            val fnName = pat.find(js)?.groupValues?.get(1) ?: continue
            findNamedFunction(js, fnName)?.let { return it }
        }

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

        val eeIdx = js.indexOf("enhanced_except_")
        if (eeIdx > 0) {
            val windowStart = (eeIdx - 12_000).coerceAtLeast(0)
            val window = js.substring(windowStart, eeIdx)
            val fnHeaderMatches = Regex("""(?:(?:var|let|const)\s+([a-zA-Z0-9_$]{1,6})\s*=\s*function|function\s+([a-zA-Z0-9_$]{1,6}))\s*\(([a-zA-Z_$][a-zA-Z0-9_$]*)\)\s*\{""")
                .findAll(window)
                .toList()
            for (m in fnHeaderMatches.asReversed()) {
                val fnName = m.groupValues[1].ifEmpty { m.groupValues[2] }.ifBlank { null }
                val absBraceIdx = windowStart + m.range.last
                val body = findBalancedBraceBody(js, absBraceIdx) ?: continue
                if (body.contains("enhanced_except_") && body.contains(".split(")) {
                    val param = m.groupValues[3]
                    return Triple(fnName, param, body)
                }
            }
        }
        return null
    }

    private fun parsePlayerScript(js: String): CipheredPlayerCache {
        val lookupTable = extractLookupTable(js)
        val topIndex = indexTopLevelStatements(js)

        val sigOps = runCatching { extractSigOps(js) }.getOrNull()
        val modernSig = if (sigOps == null) {
            runCatching { extractModernSigFn(js, topIndex, lookupTable) }.getOrNull()
        } else null
        val sigFallback = if (sigOps == null && modernSig == null) {
            runCatching { extractSigFallback(js, topIndex, lookupTable) }.getOrNull()
        } else null

        val modernN = runCatching { extractModernNFn(js, topIndex, lookupTable) }.getOrNull()
        val legacyNFn = if (modernN == null) extractNFn(js) else null
        val legacyNPrelude = legacyNFn?.let { (fnName, _, body) ->
            val guards = findGuardStatements(js, body, topIndex)
            buildPreludeFromIndex(
                index = topIndex,
                lookupTable = lookupTable,
                rootNames = listOfNotNull(fnName),
                extraSnippets = guards,
                seedText = body
            ).takeIf { it.isNotBlank() } ?: guards.joinToString("\n")
        }

        val sts = extractStsFromJs(js)

        if (sigOps == null && modernSig == null && sigFallback == null &&
            modernN == null && legacyNFn == null && sts == null
        ) {
            throw IllegalStateException("The player challenge format is unsupported.")
        }

        return CipheredPlayerCache(
            sigOps = sigOps,
            modernSig = modernSig,
            sigJsSnippet = sigFallback?.third,
            sigParam = sigFallback?.first,
            sigBody = sigFallback?.second,
            modernN = modernN,
            nFnParam = legacyNFn?.second,
            nFnBody = legacyNFn?.third,
            nPrelude = legacyNPrelude,
            sts = sts
        )
    }

    private fun readCachedScript(playerId: String): String? {
        val dir = scriptDiskCacheDir ?: return null
        val safeId = playerId.replace(Regex("[^a-zA-Z0-9_-]"), "")
        if (safeId.isBlank()) return null
        val file = File(dir, "base_$safeId.js")
        return runCatching {
            if (!file.isFile || file.length() <= 1024L) return@runCatching null
            file.setLastModified(System.currentTimeMillis())
            file.readText()
        }.getOrNull()
    }

    private fun extractStsFromJs(js: String): Int? =
        STS_VALUE_REGEX.find(js)?.groupValues?.get(1)?.toIntOrNull()

    private fun lockForPlayerJs(playerId: String): Mutex =
        playerJsLocks.getOrPut(playerId) { Mutex() }

    private fun readSoftPlayerJs(playerId: String): String? =
        synchronized(playerJsCache) { playerJsCache[playerId]?.get() }

    private fun writeSoftPlayerJs(playerId: String, js: String) {
        synchronized(playerJsCache) {
            playerJsCache[playerId] = SoftReference(js)
        }
    }

    private fun writeCachedScript(playerId: String, js: String) {
        val dir = scriptDiskCacheDir ?: return
        val safeId = playerId.replace(Regex("[^a-zA-Z0-9_-]"), "")
        if (safeId.isBlank() || js.length <= 1024) return
        runCatching {
            val file = File(dir, "base_$safeId.js")
            val tmp = File(dir, "base_${safeId}_${UUID.randomUUID()}.tmp")
            try {
                tmp.writeText(js)
                if (!tmp.renameTo(file)) {
                    file.writeText(js)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            val cached = dir.listFiles { f -> f.isFile && f.name.endsWith(".js") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            cached.drop(3).forEach { it.delete() }
        }
    }

    private suspend fun loadPlayerJsText(httpClient: OkHttpClient, playerId: String): String {
        readSoftPlayerJs(playerId)?.let { return it }
        return lockForPlayerJs(playerId).withLock {
            readSoftPlayerJs(playerId)?.let { return@withLock it }
            val diskCached = withContext(Dispatchers.IO) { readCachedScript(playerId) }
            if (diskCached != null) {
                writeSoftPlayerJs(playerId, diskCached)
                return@withLock diskCached
            }
            val fetched = fetchText(
                httpClient,
                "https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js"
            )
            writeSoftPlayerJs(playerId, fetched)
            withContext(Dispatchers.IO) { writeCachedScript(playerId, fetched) }
            fetched
        }
    }

    suspend fun extractWaaApiKey(
        httpClient: OkHttpClient,
        playerIdHint: String? = null
    ): String? {
        val pid = playerIdHint ?: getOrFetchPlayerId(httpClient, null) ?: return null
        val js = runCatching { loadPlayerJsText(httpClient, pid) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull() ?: return null
        return Regex(""""X-Goog-Api-Key"\]="(AIza[0-9A-Za-z_-]{20,})"""")
            .find(js)?.groupValues?.get(1)
    }

    private suspend fun loadPlayerCache(httpClient: OkHttpClient, playerId: String): CipheredPlayerCache {
        cacheMutex.withLock {
            playerCache[playerId]?.let { return it }
        }
        val js = loadPlayerJsText(httpClient, playerId)
        val entry = withContext(Dispatchers.Default) { parsePlayerScript(js) }
        entry.sts?.let { stsCache[playerId] = it }
        cacheMutex.withLock {
            playerCache[playerId] = entry
        }
        return entry
    }

    /**
     * Exposed for deterministic JVM verification against live or captured player bundles.
     */
    internal fun decipherForTest(
        playerJs: String,
        s: String? = null,
        n: String? = null
    ): Pair<String?, String?> {
        val cache = parsePlayerScript(playerJs)
        val solvedSig = s?.let { sig ->
            when {
                cache.sigOps != null -> applySigOps(sig, cache.sigOps)
                cache.modernSig != null -> evaluateRhinoModernCall(
                    fnName = cache.modernSig.fnName,
                    arg1 = cache.modernSig.arg1,
                    arg2 = cache.modernSig.arg2,
                    input = sig,
                    prelude = cache.modernSig.prelude
                )
                cache.sigBody != null && cache.sigParam != null -> evaluateRhinoTransform(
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
                cache.modernN != null -> evaluateRhinoModernCall(
                    fnName = cache.modernN.fnName,
                    arg1 = cache.modernN.arg1,
                    arg2 = cache.modernN.arg2,
                    input = nVal,
                    prelude = cache.modernN.prelude
                )
                !cache.nFnBody.isNullOrBlank() -> evaluateRhinoTransform(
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

    suspend fun getSignatureTimestamp(
        httpClient: OkHttpClient,
        playerIdHint: String? = null
    ): Int? {
        val pid = playerIdHint ?: getOrFetchPlayerId(httpClient, null) ?: return null
        stsCache[pid]?.let { return it }
        cacheMutex.withLock {
            playerCache[pid]?.sts?.let { sts ->
                stsCache[pid] = sts
                return sts
            }
        }
        return runCatching {
            val js = loadPlayerJsText(httpClient, pid)
            withContext(Dispatchers.Default) { extractStsFromJs(js) }?.also { sts ->
                stsCache[pid] = sts
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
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

    private fun evaluateRhinoModernCall(
        fnName: String,
        arg1: Int,
        arg2: Int,
        input: String,
        prelude: String
    ): String {
        val rhino = timedRhinoFactory.enterContext()
        return try {
            val scope = rhino.initStandardObjects()
            val script = buildString {
                append("(function(){\n")
                append(RHINO_SAFE_SHIM).append('\n')
                append(prelude).append('\n')
                append("return ").append(fnName).append('(')
                    .append(arg1).append(',').append(arg2).append(',')
                    .append(JSONObject.quote(input)).append(");\n")
                append("})();")
            }
            rhino.evaluateString(scope, script, "yt-modern-challenge-solver", 1, null)?.toString() ?: ""
        } catch (err: RhinoExecutionLimitError) {
            throw IllegalStateException(err.message, err)
        } finally {
            RhinoContext.exit()
        }
    }

    private fun evaluateRhinoTransform(
        input: String,
        paramName: String,
        fnBody: String,
        prelude: String?
    ): String {
        val rhino = timedRhinoFactory.enterContext()
        return try {
            val scope = rhino.initStandardObjects()
            val script = buildString {
                append("(function(){\n")
                append(RHINO_SAFE_SHIM).append('\n')
                if (!prelude.isNullOrBlank()) {
                    append(prelude).append('\n')
                }
                append("return (function(").append(paramName).append("){")
                append(fnBody)
                append("})(").append(JSONObject.quote(input)).append(");\n")
                append("})();")
            }
            rhino.evaluateString(scope, script, "yt-challenge-solver", 1, null)?.toString() ?: ""
        } catch (err: RhinoExecutionLimitError) {
            throw IllegalStateException(err.message, err)
        } finally {
            RhinoContext.exit()
        }
    }

    private suspend fun solveNParam(
        playerId: String,
        n: String,
        cache: CipheredPlayerCache
    ): String {
        val cacheKey = "$playerId:$n"
        nSolutionMutex.withLock {
            nSolutionCache[cacheKey]?.let { return it }
        }
        val result = when {
            cache.modernN != null -> evaluateRhinoModernCall(
                fnName = cache.modernN.fnName,
                arg1 = cache.modernN.arg1,
                arg2 = cache.modernN.arg2,
                input = n,
                prelude = cache.modernN.prelude
            )
            !cache.nFnBody.isNullOrBlank() -> evaluateRhinoTransform(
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

    fun extractPlayerId(playerResponse: JSONObject): String? {
        playerResponse.optJSONObject("assets")?.optString("js")?.let { js ->
            PLAYER_ID_REGEX.find(js)?.groupValues?.get(1)?.let { return it }
        }
        val streaming = playerResponse.optJSONObject("streamingData")
        streaming?.optString("hlsManifestUrl")?.let { hls ->
            PLAYER_ID_REGEX.find(hls)?.groupValues?.get(1)?.let { return it }
        }
        for (arrayKey in listOf("adaptiveFormats", "formats")) {
            val arr = streaming?.optJSONArray(arrayKey) ?: continue
            for (i in 0 until arr.length()) {
                val url = arr.optJSONObject(i)?.optString("url") ?: continue
                PLAYER_ID_REGEX.find(url)?.groupValues?.get(1)?.let { return it }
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
        return playerIdMutex.withLock {
            cachedGlobalPlayerId?.let { return@withLock it }
            runCatching {
                val text = fetchText(httpClient, "https://www.youtube.com/iframe_api")
                PLAYER_ID_REGEX.find(text)?.groupValues?.get(1)?.also {
                    cachedGlobalPlayerId = it
                }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        }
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
                val cipher = parsedCipher
                val sVal = cipher.s
                val signature = when {
                    cache.sigOps != null -> applySigOps(sVal, cache.sigOps)
                    cache.modernSig != null -> runCatching {
                        evaluateRhinoModernCall(
                            fnName = cache.modernSig.fnName,
                            arg1 = cache.modernSig.arg1,
                            arg2 = cache.modernSig.arg2,
                            input = sVal,
                            prelude = cache.modernSig.prelude
                        )
                    }.getOrNull().orEmpty()
                    cache.sigBody != null && cache.sigParam != null -> runCatching {
                        evaluateRhinoTransform(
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
                val solved = runCatching { solveNParam(pid, nParam, cache) }.getOrNull() ?: return null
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
            val isDescriptiveAudio = com.hamp.vid.domain.AudioTrackSupport.isDescriptiveTrack(audioTrackId, audioTrackDisplayName)
            val audioLanguage = com.hamp.vid.domain.AudioTrackSupport.parseLanguageCode(audioTrackId, audioTrackDisplayName)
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
