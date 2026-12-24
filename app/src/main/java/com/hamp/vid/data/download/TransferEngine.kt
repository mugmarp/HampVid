package com.hamp.vid.data.download

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class TransferCheckpoint(
    val bytes: Long = 0,
    val total: Long = -1,
    val etag: String? = null,
    val modified: String? = null
)

data class TransferSource(
    val url: String,
    val headers: Map<String, String>,
    val expectedBytes: Long = -1,
    val mime: String? = null
)

class NetworkFailure(message: String, val retryAfterMs: Long = 0) : IOException(message)
class SourceRequired(val status: Int) : IOException("The media link needs refreshing.")
class TransferStopped : IOException("Download paused or cancelled.")
class InvalidResponse(message: String) : IOException(message)

class TransferEngine(
    private val client: OkHttpClient = sharedClient
) {
    @Volatile
    private var call: okhttp3.Call? = null

    fun cancel() {
        call?.cancel()
    }

    fun transfer(
        source: TransferSource,
        file: File,
        saved: TransferCheckpoint,
        active: () -> Boolean,
        checkpoint: (TransferCheckpoint) -> Unit,
        rateLimiter: TokenBucketRateLimiter? = null,
        onProgress: ((bytes: Long, total: Long) -> Unit)? = null
    ): TransferCheckpoint {
        var state = saved
        val hasValidator = strongEtag(state.etag) != null || state.modified != null
        val canResumeByTotal = state.total > 0 && (source.expectedBytes <= 0 || source.expectedBytes == state.total)
        if (!file.exists() || file.length() < state.bytes ||
            (state.bytes > 0 && state.bytes != state.total && !hasValidator && !canResumeByTotal)
        ) {
            state = TransferCheckpoint(total = source.expectedBytes)
        }
        file.parentFile?.mkdirs()
        java.io.RandomAccessFile(file, "rw").use { it.setLength(state.bytes) }
        checkpoint(state)
        if (state.total > 0 && state.bytes == state.total) return state

        while (true) {
            if (!active()) throw TransferStopped()
            val offset = state.bytes
            val request = Request.Builder().url(source.url).header("Accept-Encoding", "identity")
            source.headers.forEach { (key, value) ->
                if (!key.equals("range", true) && !key.equals("if-range", true) && !key.equals("accept-encoding", true)) {
                    request.header(key, value)
                }
            }
            request.header("Accept-Encoding", "identity")
            if (offset > 0) {
                request.header("Range", "bytes=$offset-")
                (state.etag ?: state.modified)?.let { validator ->
                    request.header("If-Range", validator)
                }
            }
            val builtRequest = request.build()
            val currentCall = client.newCall(builtRequest)
            call = currentCall
            val response = try {
                currentCall.execute()
            } catch (_: IOException) {
                if (!active()) throw TransferStopped()
                throw NetworkFailure("Connection interrupted. Waiting to retry.")
            }

            response.use { r ->
                if (!active()) throw TransferStopped()
                if (r.code in listOf(401, 403, 404, 410)) throw SourceRequired(r.code)
                if (r.code == 408 || r.code == 425 || r.code == 429 || r.code in 500..599) {
                    throw NetworkFailure("Temporary server failure (HTTP ${r.code}).", retryAfter(r.header("Retry-After")))
                }
                if (r.code == 416 && offset > 0) {
                    state = TransferCheckpoint(total = source.expectedBytes)
                    java.io.RandomAccessFile(file, "rw").use { it.setLength(0) }
                    checkpoint(state)
                    return@use
                }
                if (r.code != 200 && r.code != 206) throw InvalidResponse("Download failed (HTTP ${r.code}).")
                val mime = r.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                if (mime?.startsWith("text/") == true || mime in listOf("application/json", "application/xml", "application/problem+json")) {
                    throw InvalidResponse("The server returned a document instead of media.")
                }
                if (source.mime != null && mime != null && !isCompatibleMime(source.mime, mime)) {
                    throw InvalidResponse("The server returned an incompatible media type ($mime).")
                }
                if (r.header("Content-Encoding")?.let { !it.equals("identity", true) } == true) {
                    throw InvalidResponse("Encoded media cannot be safely resumed.")
                }
                val body = r.body ?: throw InvalidResponse("The server returned no media body.")
                val etag = if (r.headers.values("ETag").size == 1) strongEtag(r.header("ETag")) else null
                val modified = if (r.headers.values("ETag").isEmpty() && r.headers.values("Last-Modified").size == 1 && r.headers.values("Date").size == 1) {
                    strongLastModified(r.header("Last-Modified"), r.header("Date"))
                } else null
                val redirectedAcrossHost = !r.request.url.host.equals(builtRequest.url.host, ignoreCase = true)
                val expectedEnd: Long
                if (r.code == 206) {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(r.header("Content-Range") ?: "")
                        ?: throw InvalidResponse("The server returned an invalid byte range.")
                    val values = range.groupValues.drop(1).map { it.toLongOrNull() ?: throw InvalidResponse("Invalid range size.") }
                    val (start, end, total) = values
                    if (start != offset || end < start || total <= end ||
                        (source.expectedBytes > 0 && total != source.expectedBytes) ||
                        (state.total > 0 && total != state.total) ||
                        (body.contentLength() >= 0 && body.contentLength() != end - start + 1)
                    ) {
                        if (redirectedAcrossHost && offset > 0) {
                            state = TransferCheckpoint(total = source.expectedBytes)
                            java.io.RandomAccessFile(file, "rw").use { it.setLength(0) }
                            checkpoint(state)
                            return@use
                        }
                        throw InvalidResponse("The byte range does not match the saved file.")
                    }
                    val validatorMismatch = if (!redirectedAcrossHost && offset > 0) {
                        when {
                            state.etag != null -> etag != state.etag
                            state.modified != null -> modified != state.modified
                            else -> false
                        }
                    } else {
                        false
                    }
                    if (validatorMismatch) {
                        state = TransferCheckpoint(total = source.expectedBytes)
                        java.io.RandomAccessFile(file, "rw").use { it.setLength(0) }
                        checkpoint(state)
                        return@use
                    }
                    state = TransferCheckpoint(
                        bytes = offset,
                        total = total,
                        etag = etag ?: state.etag.takeIf { !redirectedAcrossHost },
                        modified = modified ?: state.modified.takeIf { !redirectedAcrossHost }
                    )
                    expectedEnd = end + 1
                } else {
                    val total = body.contentLength()
                    if (source.expectedBytes > 0 && total >= 0 && total != source.expectedBytes) {
                        throw InvalidResponse("The response size changed. Refresh the media link.")
                    }
                    state = TransferCheckpoint(0, if (source.expectedBytes > 0) source.expectedBytes else total, etag, modified)
                    java.io.RandomAccessFile(file, "rw").use { it.setLength(0) }
                    expectedEnd = state.total
                }
                checkpoint(state)
                var written = state.bytes
                var committed = written
                var lastCommit = System.nanoTime()
                var lastProgressEmit = lastCommit
                onProgress?.invoke(written, state.total)
                FileOutputStream(file, true).use { output ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    try {
                        while (true) {
                            if (!active()) throw TransferStopped()
                            val count = try {
                                input.read(buffer)
                            } catch (_: IOException) {
                                if (!active()) throw TransferStopped()
                                throw NetworkFailure("Connection interrupted. Waiting to retry.")
                            }
                            if (count == -1) break
                            if (expectedEnd >= 0 && written + count > expectedEnd) {
                                throw InvalidResponse("The response exceeds its declared size.")
                            }
                            output.write(buffer, 0, count)
                            written += count
                            rateLimiter?.acquire(count, active)
                            val nowNanos = System.nanoTime()
                            if (onProgress != null && nowNanos - lastProgressEmit >= 250_000_000L) {
                                onProgress.invoke(written, state.total)
                                lastProgressEmit = nowNanos
                            }
                            if (written - committed >= 1024 * 1024 || nowNanos - lastCommit >= 1_000_000_000L) {
                                if (!active()) throw TransferStopped()
                                state = state.copy(bytes = written)
                                checkpoint(state)
                                committed = written
                                lastCommit = nowNanos
                            }
                        }
                    } finally {
                        runCatching { output.fd.sync() }
                        val canPersistPartial = state.etag != null || state.modified != null || state.total > 0 ||
                            (expectedEnd >= 0 && written == expectedEnd)
                        if (active() && (written == 0L || canPersistPartial)) {
                            state = state.copy(bytes = written)
                            checkpoint(state)
                        }
                    }
                }
                if (expectedEnd >= 0 && written != expectedEnd) throw NetworkFailure("The connection ended before the media was complete.")
                if (written <= 0) throw InvalidResponse("The download is empty.")
                state = state.copy(bytes = written, total = if (state.total < 0) written else state.total)
                checkpoint(state)
                if (state.bytes == state.total) return state
                if (written <= offset || (state.total <= 0 && state.etag == null && state.modified == null)) {
                    throw InvalidResponse("The server did not provide a validator for partial media.")
                }
            }
        }
    }

    companion object {
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        fun strongEtag(value: String?): String? = value?.trim()?.takeIf { tag ->
            tag.length >= 2 && tag.first() == '"' && tag.last() == '"' &&
                tag.substring(1, tag.length - 1).all { it.code == 0x21 || it.code in 0x23..0x7e || it.code in 0x80..0xff }
        }

        private fun httpDate(value: String?): Long? = try {
            val position = java.text.ParsePosition(0)
            val parsed = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }.parse(value ?: "", position)
            if (parsed != null && position.index == value?.length) parsed.time else null
        } catch (_: Exception) {
            null
        }

        fun strongLastModified(value: String?, date: String?): String? {
            val modified = httpDate(value) ?: return null
            val observed = httpDate(date) ?: return null
            return value?.takeIf { observed - modified >= 60000 }
        }

        fun retryAfter(value: String?, now: Long = System.currentTimeMillis()): Long {
            if (value == null) return 0
            val seconds = value.trim().toLongOrNull()
            if (seconds != null) return seconds.coerceIn(0, 86400) * 1000
            return try {
                val parsedDate = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }.parse(value) ?: return 0
                (parsedDate.time - now).coerceIn(0, 86400000)
            } catch (_: Exception) {
                0
            }
        }

        internal fun isCompatibleMime(expectedMime: String, actualMime: String): Boolean {
            val expected = expectedMime.substringBefore(';').trim().lowercase(Locale.ROOT)
            val actual = actualMime.substringBefore(';').trim().lowercase(Locale.ROOT)
            if (actual == "application/octet-stream" || actual == expected) return true
            val mp4Aliases = setOf("video/mp4", "audio/mp4", "video/x-m4v", "audio/x-m4a", "audio/m4a")
            if (expected in mp4Aliases && actual in mp4Aliases) return true
            val webmAliases = setOf("video/webm", "audio/webm")
            if (expected in webmAliases && actual in webmAliases) return true
            return false
        }
    }
}
