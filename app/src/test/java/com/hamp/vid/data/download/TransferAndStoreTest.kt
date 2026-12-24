package com.hamp.vid.data.download

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TransferAndStoreTest {

    @Test
    fun `MediaValidation matchesContainer identifies MP4, WebM, Ogg, MP3 and rejects HTML`() {
        val mp4Header = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        val webmHeader = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + "webm".toByteArray(Charsets.ISO_8859_1)
        val oggHeader = "OggS\u0000".toByteArray(Charsets.US_ASCII)
        val id3Header = "ID3\u0003".toByteArray(Charsets.US_ASCII)
        val htmlHeader = "<!DOCTYPE html>".toByteArray(Charsets.US_ASCII)

        assertTrue(MediaValidation.matchesContainer(mp4Header, "video/mp4"))
        assertTrue(MediaValidation.matchesContainer(mp4Header, "audio/mp4; codecs=\"mp4a.40.2\""))
        assertTrue(MediaValidation.matchesContainer(webmHeader, "audio/webm"))
        assertTrue(MediaValidation.matchesContainer(oggHeader, "audio/ogg"))
        assertTrue(MediaValidation.matchesContainer(id3Header, "audio/mpeg"))

        assertFalse(MediaValidation.matchesContainer(htmlHeader, "video/mp4"))
        assertFalse(MediaValidation.matchesContainer(mp4Header, "audio/webm"))
        assertFalse(MediaValidation.matchesContainer(ByteArray(2), "video/mp4"))
    }

    @Test
    fun `PublicationRecovery verifies eligibility, size checks, ownership, and completion vs failure`() {
        assertTrue(PublicationRecovery.eligible("publishing", 1024L))
        assertTrue(PublicationRecovery.eligible("processing", 1024L))
        assertFalse(PublicationRecovery.eligible("publishing", 0L))
        assertFalse(PublicationRecovery.eligible("completed", 1024L))

        val tempFile = File.createTempFile("pub_test", ".mp4").apply {
            writeBytes(ByteArray(128) { it.toByte() })
            deleteOnExit()
        }

        var completed = false
        var failed = false
        val ok = PublicationRecovery.recover(
            file = tempFile,
            expectedSize = 128L,
            owns = { true },
            validate = { },
            complete = { completed = true },
            fail = { failed = true }
        )
        assertEquals(PublicationRecovery.Result.COMPLETED, ok)
        assertTrue(completed)
        assertFalse(failed)

        completed = false
        failed = false
        val badSize = PublicationRecovery.recover(
            file = tempFile,
            expectedSize = 256L,
            owns = { true },
            validate = { },
            complete = { completed = true },
            fail = { failed = true }
        )
        assertEquals(PublicationRecovery.Result.FAILED, badSize)
        assertFalse(completed)
        assertTrue(failed)

        val stale = PublicationRecovery.recover(
            file = tempFile,
            expectedSize = 128L,
            owns = { false },
            validate = { },
            complete = { },
            fail = { }
        )
        assertEquals(PublicationRecovery.Result.STALE, stale)

        tempFile.delete()
        val missing = PublicationRecovery.recover(
            file = tempFile,
            expectedSize = 128L,
            owns = { true },
            validate = { },
            complete = { },
            fail = { }
        )
        assertEquals(PublicationRecovery.Result.MISSING, missing)
    }

    @Test
    fun `DownloadStore upgrades v1 DB to v2 and tracks dual mux-av checkpoints and cleanup`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("hampvid_download_jobs.db")
        dbFile.parentFile?.mkdirs()

        // Seed a schema v1 database prior to opening DownloadStore (v2)
        val v1Helper = object : SQLiteOpenHelper(context, "hampvid_download_jobs.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE control(epoch INTEGER NOT NULL)")
                db.execSQL("INSERT INTO control VALUES(3)")
                db.execSQL(
                    """CREATE TABLE jobs(
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL UNIQUE,
                        data TEXT NOT NULL,
                        status TEXT NOT NULL,
                        bytes INTEGER NOT NULL DEFAULT 0,
                        total INTEGER NOT NULL DEFAULT -1,
                        etag TEXT,
                        modified TEXT,
                        run TEXT,
                        failures INTEGER NOT NULL DEFAULT 0,
                        nextRetry INTEGER NOT NULL DEFAULT 0,
                        error TEXT,
                        outputSize INTEGER NOT NULL DEFAULT 0
                    )"""
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        v1Helper.writableDatabase.close()
        v1Helper.close()

        val store = DownloadStore(context)
        try {
            assertEquals(3L, store.epoch())
            val meta = JSONObject().apply {
                put("videoId", "dQw4w9WgXcQ")
                put("fileName", "dQw4w9WgXcQ.mp4")
                put("uri", "https://cdn.example.com/video.mp4")
                put("audioUri", "https://cdn.example.com/audio.m4a")
                put("processing", "mux-av")
                put("catalogue", JSONObject().apply {
                    put("title", "Test Video")
                    put("format", "mp4")
                    put("mimeType", "video/mp4")
                })
            }
            val inserted = store.insert("dQw4w9WgXcQ.mp4", meta)
            assertEquals(0L, inserted.audioCheckpoint.bytes)
            assertEquals(-1L, inserted.audioCheckpoint.total)

            val activeRow = store.begin(inserted.id)
            assertTrue(store.owns(activeRow.id, activeRow.run))
            assertFalse(store.owns(activeRow.id, "wrong-run-id"))

            store.checkpoint(activeRow.id, activeRow.run, TransferCheckpoint(bytes = 600L, total = 1000L, etag = "\"v1\""))
            store.audioCheckpoint(activeRow.id, activeRow.run, TransferCheckpoint(bytes = 200L, total = 500L, etag = "\"a1\""))

            val snap = store.snapshot(requireNotNull(store.row(activeRow.id)))
            assertEquals(800L, snap.bytes)
            assertEquals(1500L, snap.total)
            assertEquals(800f / 1500f, snap.progress, 0.001f)
            assertTrue(snap.processing)

            assertThrows(TransferStopped::class.java) {
                store.audioCheckpoint(activeRow.id, "wrong-run-id", TransferCheckpoint(bytes = 300L, total = 500L))
            }

            store.update(activeRow.id, ContentValues().apply { put("outputSize", 1450L) })
            store.complete(activeRow.id)
            val completedRow = requireNotNull(store.row(activeRow.id))
            assertEquals("completed", completedRow.status)
            assertFalse(completedRow.data.has("uri"))
            assertFalse(completedRow.data.has("audioUri"))
            assertNull(completedRow.run)

            val completedSnap = store.snapshot(completedRow)
            assertEquals(1f, completedSnap.progress, 0.0001f)
            assertEquals(1450L, completedSnap.sizeBytes)
        } finally {
            store.close()
        }
    }

    @Test
    fun `NativeDownloads validates mux-av schema and resets dual checkpoints in replaceSource`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nd = NativeDownloads.get(context)
        val epoch = nd.epoch()

        // Invalid: mux-av without audioUri
        val missingAudio = JSONObject().apply {
            put("videoId", "abcDEF12345")
            put("fileName", "abcDEF12345.mp4")
            put("uri", "https://cdn.example.com/v.mp4")
            put("processing", "mux-av")
        }
        assertThrows(IllegalArgumentException::class.java) {
            nd.enqueue(missingAudio, epoch)
        }

        // Invalid: mux-av with .m4a target filename
        val wrongExt = JSONObject(missingAudio.toString()).apply {
            put("fileName", "abcDEF12345.m4a")
            put("audioUri", "https://cdn.example.com/a.m4a")
        }
        assertThrows(IllegalArgumentException::class.java) {
            nd.enqueue(wrongExt, epoch)
        }

        // Valid mux-av enqueue
        val valid = JSONObject().apply {
            put("videoId", "abcDEF12345")
            put("fileName", "abcDEF12345.mp4")
            put("uri", "https://cdn.example.com/v1.mp4")
            put("expectedBytes", 2048L)
            put("expectedMimeType", "video/mp4")
            put("processing", "mux-av")
            put("audioUri", "https://cdn.example.com/a1.m4a")
            put("audioExpectedBytes", 512L)
            put("audioExpectedMimeType", "audio/mp4")
            put("catalogue", JSONObject().apply {
                put("title", "Mux Test")
                put("format", "mp4")
                put("mimeType", "video/mp4")
            })
        }
        val item = nd.enqueue(valid, nd.epoch())
        assertEquals("queued", item.status)

        // Simulate prior dual-track progress + expiry failure
        val row = nd.store.begin(item.id)
        nd.store.checkpoint(row.id, row.run, TransferCheckpoint(bytes = 1024L, total = 2048L, etag = "\"ve1\""))
        nd.store.audioCheckpoint(row.id, row.run, TransferCheckpoint(bytes = 256L, total = 512L, etag = "\"ae1\""))
        nd.store.state(row.id, "needs-source", "Expired")

        // Replace both video + audio URLs and verify dual checkpoints reset cleanly
        nd.replaceSource(
            item.id,
            mapOf(
                "uri" to "https://cdn.example.com/v2.mp4",
                "headers" to mapOf("User-Agent" to "HampVidTest"),
                "expectedBytes" to 4096L,
                "expectedMimeType" to "video/mp4",
                "processing" to "mux-av",
                "expiresAt" to 9_999_999_999_999L,
                "audioUri" to "https://cdn.example.com/a2.m4a",
                "audioHeaders" to mapOf("User-Agent" to "HampVidTest"),
                "audioExpectedBytes" to 1024L,
                "audioExpectedMimeType" to "audio/mp4",
                "audioExpiresAt" to 9_999_999_999_999L
            )
        )

        val refreshed = requireNotNull(nd.store.row(item.id))
        assertEquals("queued", refreshed.status)
        assertEquals("https://cdn.example.com/v2.mp4", refreshed.data.getString("uri"))
        assertEquals("https://cdn.example.com/a2.m4a", refreshed.data.getString("audioUri"))
        assertEquals(0L, refreshed.checkpoint.bytes)
        assertEquals(-1L, refreshed.checkpoint.total)
        assertNull(refreshed.checkpoint.etag)
        assertEquals(0L, refreshed.audioCheckpoint.bytes)
        assertEquals(-1L, refreshed.audioCheckpoint.total)
        assertNull(refreshed.audioCheckpoint.etag)

        nd.remove("abcDEF12345.mp4")
        assertNull(nd.store.byName("abcDEF12345.mp4"))
    }

    @Test
    fun `TransferEngine pauses and resumes via Range and ETag, resets on ETag change, and detects 403 and HTML`() {
        val fullPayload = ByteArray(16_384) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val updatedPayload = ByteArray(8_192) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val mode = AtomicInteger(0) // 0=drop after 4096, 1=serve rest on Range, 2=changed ETag full 200, 3=403, 4=HTML
        val seenRangeHeader = mutableListOf<String?>()
        val seenIfRangeHeader = mutableListOf<String?>()

        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                socket.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    val requestLine = reader.readLine() ?: return@use
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                        }
                    }
                    seenRangeHeader.add(headers["range"])
                    seenIfRangeHeader.add(headers["if-range"])

                    val out = s.getOutputStream()
                    when (mode.get()) {
                        0 -> {
                            // Claim full 16384 length with strong ETag, send 4096 bytes then drop TCP socket
                            val hdr = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: video/mp4\r\n")
                                append("Content-Length: ${fullPayload.size}\r\n")
                                append("ETag: \"v1\"\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(hdr.toByteArray(Charsets.US_ASCII))
                            out.write(fullPayload, 0, 4096)
                            out.flush()
                        }
                        1 -> {
                            val range = headers["range"] ?: ""
                            val start = Regex("bytes=(\\d+)-").find(range)?.groupValues?.get(1)?.toInt() ?: 0
                            val end = fullPayload.size - 1
                            val chunk = fullPayload.size - start
                            val hdr = buildString {
                                append("HTTP/1.1 206 Partial Content\r\n")
                                append("Content-Type: video/mp4\r\n")
                                append("Content-Range: bytes $start-$end/${fullPayload.size}\r\n")
                                append("Content-Length: $chunk\r\n")
                                append("ETag: \"v1\"\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(hdr.toByteArray(Charsets.US_ASCII))
                            out.write(fullPayload, start, chunk)
                            out.flush()
                        }
                        2 -> {
                            // Ignore Range because ETag changed to "v2", serve HTTP 200 with updated payload
                            val hdr = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: video/mp4\r\n")
                                append("Content-Length: ${updatedPayload.size}\r\n")
                                append("ETag: \"v2\"\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(hdr.toByteArray(Charsets.US_ASCII))
                            out.write(updatedPayload)
                            out.flush()
                        }
                        3 -> {
                            out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                        }
                        4 -> {
                            val html = "<html>blocked</html>".toByteArray(Charsets.US_ASCII)
                            out.write(
                                "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n"
                                    .toByteArray(Charsets.US_ASCII)
                            )
                            out.write(html)
                            out.flush()
                        }
                    }
                    Unit
                }
            }
        }

        try {
            val baseUrl = "http://127.0.0.1:${server.localPort}/media.mp4"
            val engine = TransferEngine()
            val partFile = File.createTempFile("transfer_test", ".part").apply { deleteOnExit() }
            var latestCheckpoint = TransferCheckpoint()

            // Phase 1: Drop mid-stream after 4096 bytes -> expects NetworkFailure & saved checkpoint bytes == 4096
            mode.set(0)
            assertThrows(NetworkFailure::class.java) {
                engine.transfer(
                    source = TransferSource(baseUrl, emptyMap(), expectedBytes = fullPayload.size.toLong(), mime = "video/mp4"),
                    file = partFile,
                    saved = TransferCheckpoint(),
                    active = { true },
                    checkpoint = { latestCheckpoint = it }
                )
            }
            assertEquals(4096L, latestCheckpoint.bytes)
            assertEquals(fullPayload.size.toLong(), latestCheckpoint.total)
            assertEquals("\"v1\"", latestCheckpoint.etag)

            // Phase 2: Resume from saved checkpoint -> sends Range: bytes=4096- + If-Range: "v1"
            mode.set(1)
            val completed = engine.transfer(
                source = TransferSource(baseUrl, emptyMap(), expectedBytes = fullPayload.size.toLong(), mime = "video/mp4"),
                file = partFile,
                saved = latestCheckpoint,
                active = { true },
                checkpoint = { latestCheckpoint = it }
            )
            assertEquals(fullPayload.size.toLong(), completed.bytes)
            assertEquals(fullPayload.size.toLong(), completed.total)
            assertTrue(fullPayload.contentEquals(partFile.readBytes()))
            assertEquals("bytes=4096-", seenRangeHeader.last())
            assertEquals("\"v1\"", seenIfRangeHeader.last())

            // Phase 3: Server resource changed (new ETag "v2", HTTP 200) -> overwrites file cleanly
            mode.set(2)
            val revalidated = engine.transfer(
                source = TransferSource(baseUrl, emptyMap(), expectedBytes = -1L, mime = "video/mp4"),
                file = partFile,
                saved = TransferCheckpoint(bytes = 4096L, total = fullPayload.size.toLong(), etag = "\"v1\""),
                active = { true },
                checkpoint = { latestCheckpoint = it }
            )
            assertEquals(updatedPayload.size.toLong(), revalidated.bytes)
            assertEquals("\"v2\"", revalidated.etag)
            assertTrue(updatedPayload.contentEquals(partFile.readBytes()))

            // Phase 4: HTTP 403 throws SourceRequired(403)
            mode.set(3)
            val sourceReqErr = assertThrows(SourceRequired::class.java) {
                engine.transfer(
                    source = TransferSource(baseUrl, emptyMap()),
                    file = partFile,
                    saved = TransferCheckpoint(),
                    active = { true },
                    checkpoint = { }
                )
            }
            assertEquals(403, sourceReqErr.status)

            // Phase 5: text/html throws InvalidResponse
            mode.set(4)
            assertThrows(InvalidResponse::class.java) {
                engine.transfer(
                    source = TransferSource(baseUrl, emptyMap()),
                    file = partFile,
                    saved = TransferCheckpoint(),
                    active = { true },
                    checkpoint = { }
                )
            }
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun `TransferEngine resumes without ETag when Content-Range total matches and across 302 CDN redirect`() {
        val fullPayload = ByteArray(12_288) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }
        val edgeServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val redirectServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val redirectorAttempt = AtomicInteger(0)

        val edgeThread = thread(isDaemon = true) {
            while (!edgeServer.isClosed) {
                val socket = try {
                    edgeServer.accept()
                } catch (_: Exception) {
                    break
                }
                socket.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    reader.readLine() ?: return@use
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                        }
                    }
                    val range = headers["range"] ?: ""
                    val start = Regex("bytes=(\\d+)-").find(range)?.groupValues?.get(1)?.toInt() ?: 0
                    val end = fullPayload.size - 1
                    val chunk = fullPayload.size - start
                    val out = s.getOutputStream()
                    // Omit ETag and Last-Modified completely (simulating CDN edge without validators)
                    val hdr = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Type: video/mp4\r\n")
                        append("Content-Range: bytes $start-$end/${fullPayload.size}\r\n")
                        append("Content-Length: $chunk\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.US_ASCII))
                    out.write(fullPayload, start, chunk)
                    out.flush()
                }
            }
        }

        val redirectThread = thread(isDaemon = true) {
            while (!redirectServer.isClosed) {
                val socket = try {
                    redirectServer.accept()
                } catch (_: Exception) {
                    break
                }
                socket.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    reader.readLine() ?: return@use
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = s.getOutputStream()
                    if (redirectorAttempt.getAndIncrement() == 0) {
                        // First request drops after 4096 bytes with NO ETag/Last-Modified
                        val hdr = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: video/mp4\r\n")
                            append("Content-Length: ${fullPayload.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(hdr.toByteArray(Charsets.US_ASCII))
                        out.write(fullPayload, 0, 4096)
                        out.flush()
                    } else {
                        // Second request redirects to a different host (localhost -> 127.0.0.1)
                        val hdr = buildString {
                            append("HTTP/1.1 302 Found\r\n")
                            append("Location: http://127.0.0.1:${edgeServer.localPort}/edge.mp4\r\n")
                            append("Content-Length: 0\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(hdr.toByteArray(Charsets.US_ASCII))
                        out.flush()
                    }
                }
            }
        }

        try {
            val engine = TransferEngine()
            val partFile = File.createTempFile("redirect_resume", ".part").apply { deleteOnExit() }
            var saved = TransferCheckpoint()

            assertThrows(NetworkFailure::class.java) {
                engine.transfer(
                    source = TransferSource(
                        url = "http://localhost:${redirectServer.localPort}/video.mp4",
                        headers = emptyMap(),
                        expectedBytes = fullPayload.size.toLong(),
                        mime = "video/mp4"
                    ),
                    file = partFile,
                    saved = saved,
                    active = { true },
                    checkpoint = { saved = it }
                )
            }
            assertEquals(4096L, saved.bytes)
            assertEquals(fullPayload.size.toLong(), saved.total)
            assertNull(saved.etag)

            val done = engine.transfer(
                source = TransferSource(
                    url = "http://localhost:${redirectServer.localPort}/video.mp4",
                    headers = emptyMap(),
                    expectedBytes = fullPayload.size.toLong(),
                    mime = "video/mp4"
                ),
                file = partFile,
                saved = saved,
                active = { true },
                checkpoint = { saved = it }
            )
            assertEquals(fullPayload.size.toLong(), done.bytes)
            assertEquals(fullPayload.size.toLong(), done.total)
            assertTrue(fullPayload.contentEquals(partFile.readBytes()))
        } finally {
            redirectServer.close()
            edgeServer.close()
            redirectThread.join(1000)
            edgeThread.join(1000)
        }
    }

    @Test
    fun `DownloadStore removes corrupt row and orphaned file so same name can be re-inserted`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DownloadStore(context)
        try {
            val badName = "corrupt_reinsert_test.mp4"
            val values = ContentValues().apply {
                put("name", badName)
                put("data", "{not-valid-json")
                put("status", "queued")
            }
            val badId = store.writableDatabase.insertOrThrow("jobs", null, values).toInt()
            val orphanPart = File(store.root, ".job-$badId.part").apply { writeText("partial") }
            assertTrue(orphanPart.exists())

            assertNull(store.byName(badName))
            assertFalse(orphanPart.exists())

            val validMeta = JSONObject().apply {
                put("videoId", "validVid1234")
                put("fileName", badName)
                put("uri", "https://cdn.example.com/ok.mp4")
            }
            val reinserted = store.insert(badName, validMeta)
            assertEquals(badName, reinserted.name)
            store.remove(reinserted.id)
        } finally {
            store.close()
        }
    }
}
