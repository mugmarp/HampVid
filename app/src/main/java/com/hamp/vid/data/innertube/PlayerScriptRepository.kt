package com.hamp.vid.data.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches, caches (soft memory + bounded disk), and indexes YouTube's `base.js` player
 * script metadata (player ID, signature timestamp, WAA API key, parsed cipher cache).
 */
internal object PlayerScriptRepository {

    private const val WEB_USER_AGENT = InnerTubeConstants.WATCH_WEB_USER_AGENT
    private val PLAYER_ID_REGEX = Regex("""(?:\\/|/)s(?:\\/|/)player(?:\\/|/)([a-zA-Z0-9_-]+)(?:\\/|/)""")

    private val cacheMutex = Mutex()
    private val playerCache = object : LinkedHashMap<String, PlayerJsParser.CipheredPlayerCache>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, PlayerJsParser.CipheredPlayerCache>?
        ): Boolean = size > 8
    }

    private val playerIdMutex = Mutex()
    private val playerJsLocks = ConcurrentHashMap<String, Mutex>()
    private val playerJsCache = object : LinkedHashMap<String, SoftReference<String>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SoftReference<String>>?): Boolean = size > 2
    }
    private val stsCache = ConcurrentHashMap<String, Int>()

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

    private suspend fun fetchText(httpClient: OkHttpClient, url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", WEB_USER_AGENT).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Fetch failed (${resp.code}) for $url")
            resp.body?.string() ?: ""
        }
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

    suspend fun loadPlayerJsText(httpClient: OkHttpClient, playerId: String): String {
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

    suspend fun loadPlayerCache(
        httpClient: OkHttpClient,
        playerId: String
    ): PlayerJsParser.CipheredPlayerCache {
        cacheMutex.withLock {
            playerCache[playerId]?.let { return it }
        }
        val js = loadPlayerJsText(httpClient, playerId)
        val entry = withContext(Dispatchers.Default) { PlayerJsParser.parsePlayerScript(js) }
        entry.sts?.let { stsCache[playerId] = it }
        cacheMutex.withLock {
            playerCache[playerId] = entry
        }
        return entry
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
            withContext(Dispatchers.Default) { PlayerJsParser.extractStsFromJs(js) }?.also { sts ->
                stsCache[pid] = sts
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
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

    suspend fun getOrFetchPlayerId(httpClient: OkHttpClient, playerResponse: JSONObject?): String? {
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
}
