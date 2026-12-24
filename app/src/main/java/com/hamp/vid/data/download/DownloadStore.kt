package com.hamp.vid.data.download

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class DownloadRow(
    val id: Int,
    val name: String,
    val data: JSONObject,
    val status: String,
    val checkpoint: TransferCheckpoint,
    val audioCheckpoint: TransferCheckpoint,
    val run: String?,
    val failures: Int,
    val nextRetry: Long,
    val error: String?,
    val outputSize: Long
)

data class OfflineDownloadItem(
    val id: Int,
    val fileName: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val duration: String?,
    val format: String,
    val mimeType: String?,
    val status: String,
    val progress: Float,
    val bytes: Long,
    val total: Long,
    val sizeBytes: Long?,
    val uri: String?,
    val error: String?,
    val nextRetryAt: Long,
    val processing: Boolean,
    val downloadedAt: Long = 0L,
    val resolutionHeight: Int? = null,
    val audioBitrateKbps: Int? = null,
    val audioLanguage: String? = null,
    val audioTrackKey: String? = null,
    val audioTrackLabel: String? = null,
    val hasCaptions: Boolean = false,
    val displayTitle: String? = null,
    val phase: String? = null,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val targetFormatId: String? = null,
    val includeCaptions: Boolean = true,
    val captionTrackIds: List<String> = emptyList(),
    val saveComments: Boolean = true,
    val isIndeterminateProgress: Boolean = false
) {
    val effectiveTitle: String
        get() = displayTitle?.takeIf { it.isNotBlank() } ?: title

    val fileSizeFormatted: String?
        get() {
            val bytesToShow = sizeBytes ?: total.takeIf { it > 0 } ?: return null
            return String.format(java.util.Locale.US, "%.1f MB", bytesToShow / (1024.0 * 1024.0))
        }
}

internal class DownloadStore(context: Context) : SQLiteOpenHelper(context, "hampvid_download_jobs.db", null, 2) {
    val root: File = File(context.filesDir, "hampvid-downloads").apply {
        check(isDirectory || mkdirs())
    }

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.execSQL("PRAGMA synchronous=FULL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE control(epoch INTEGER NOT NULL)")
        db.execSQL("INSERT INTO control VALUES(0)")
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
                audioBytes INTEGER NOT NULL DEFAULT 0,
                audioTotal INTEGER NOT NULL DEFAULT -1,
                audioEtag TEXT,
                audioModified TEXT,
                run TEXT,
                failures INTEGER NOT NULL DEFAULT 0,
                nextRetry INTEGER NOT NULL DEFAULT 0,
                error TEXT,
                outputSize INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE jobs ADD COLUMN audioBytes INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE jobs ADD COLUMN audioTotal INTEGER NOT NULL DEFAULT -1")
            db.execSQL("ALTER TABLE jobs ADD COLUMN audioEtag TEXT")
            db.execSQL("ALTER TABLE jobs ADD COLUMN audioModified TEXT")
        }
    }

    @Synchronized
    fun epoch(): Long = readableDatabase.rawQuery("SELECT epoch FROM control", null).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }

    @Synchronized
    fun advanceEpoch() {
        writableDatabase.execSQL("UPDATE control SET epoch=epoch+1")
    }

    @Synchronized
    private fun query(selection: String? = null, args: Array<String>? = null): List<DownloadRow> {
        val result = mutableListOf<DownloadRow>()
        val corruptRows = mutableListOf<Pair<Int, String>>()
        readableDatabase.query("jobs", null, selection, args, null, null, "id DESC").use { c ->
            while (c.moveToNext()) {
                fun text(key: String): String = c.getString(c.getColumnIndexOrThrow(key))
                fun optText(key: String): String? {
                    val idx = c.getColumnIndexOrThrow(key)
                    return if (c.isNull(idx)) null else c.getString(idx)
                }
                fun number(key: String): Long = c.getLong(c.getColumnIndexOrThrow(key))
                val rowId = number("id").toInt()
                val rowName = text("name")
                val parsedData = try {
                    JSONObject(text("data")).also { obj ->
                        if (obj.optString("videoId").isBlank()) {
                            throw org.json.JSONException("Missing videoId in download metadata")
                        }
                    }
                } catch (e: org.json.JSONException) {
                    android.util.Log.w("DownloadStore", "Removing corrupt download row id=$rowId", e)
                    corruptRows.add(rowId to rowName)
                    continue
                }
                result.add(
                    DownloadRow(
                        id = rowId,
                        name = rowName,
                        data = parsedData,
                        status = text("status"),
                        checkpoint = TransferCheckpoint(
                            bytes = number("bytes"),
                            total = number("total"),
                            etag = optText("etag"),
                            modified = optText("modified")
                        ),
                        audioCheckpoint = TransferCheckpoint(
                            bytes = number("audioBytes"),
                            total = number("audioTotal"),
                            etag = optText("audioEtag"),
                            modified = optText("audioModified")
                        ),
                        run = optText("run"),
                        failures = number("failures").toInt(),
                        nextRetry = number("nextRetry"),
                        error = optText("error"),
                        outputSize = number("outputSize")
                    )
                )
            }
        }
        if (corruptRows.isNotEmpty()) {
            cleanupCorruptRows(corruptRows)
        }
        return result
    }

    private fun cleanupCorruptRows(corruptRows: List<Pair<Int, String>>) {
        val canonicalRoot = runCatching { root.canonicalFile }.getOrNull()
        for ((id, name) in corruptRows) {
            runCatching { writableDatabase.delete("jobs", "id=?", arrayOf(id.toString())) }
            runCatching {
                val candidates = listOf(
                    File(root, ".job-$id.part"),
                    File(root, ".job-$id.audio.part"),
                    File(root, ".job-$id.processed.part"),
                    File(root, "job-$id-$name")
                )
                for (file in candidates) {
                    val safeToDelete = canonicalRoot != null &&
                        file.canonicalFile.parentFile == canonicalRoot
                    if (safeToDelete && file.exists()) {
                        file.delete()
                    }
                }
            }
        }
    }

    fun rows(): List<DownloadRow> = query()
    fun row(id: Int): DownloadRow? = query("id=?", arrayOf(id.toString())).firstOrNull()
    fun byName(name: String): DownloadRow? = query("name=?", arrayOf(name)).firstOrNull()

    @Synchronized
    fun insert(name: String, data: JSONObject): DownloadRow {
        val values = ContentValues().apply {
            put("name", name)
            put("data", data.toString())
            put("status", "queued")
        }
        val id = writableDatabase.insertOrThrow("jobs", null, values)
        check(id < Int.MAX_VALUE - 1_000_000) { "Job identifier limit reached." }
        return requireNotNull(row(id.toInt()))
    }

    @Synchronized
    fun update(id: Int, values: ContentValues) {
        writableDatabase.update("jobs", values, "id=?", arrayOf(id.toString()))
    }

    fun state(id: Int, status: String, message: String? = null) = update(
        id,
        ContentValues().apply {
            put("status", status)
            if (message == null) putNull("error") else put("error", message)
        }
    )

    @Synchronized
    fun begin(id: Int): DownloadRow {
        update(
            id,
            ContentValues().apply {
                put("status", "downloading")
                put("run", UUID.randomUUID().toString())
                putNull("error")
            }
        )
        return requireNotNull(row(id))
    }

    @Synchronized
    fun claimPublication(id: Int): DownloadRow {
        val current = requireNotNull(row(id))
        check(PublicationRecovery.eligible(current.status, current.outputSize)) {
            "Publication is no longer recoverable."
        }
        update(
            id,
            ContentValues().apply {
                put("status", "publishing")
                put("run", UUID.randomUUID().toString())
            }
        )
        return requireNotNull(row(id))
    }

    @Synchronized
    fun owns(id: Int, run: String?): Boolean {
        if (run == null) return false
        return readableDatabase.rawQuery(
            "SELECT 1 FROM jobs WHERE id=? AND run=? AND status IN ('downloading','processing','publishing')",
            arrayOf(id.toString(), run)
        ).use { it.moveToFirst() }
    }

    @Synchronized
    fun checkpoint(id: Int, run: String?, state: TransferCheckpoint) {
        if (!owns(id, run)) throw TransferStopped()
        update(
            id,
            ContentValues().apply {
                put("bytes", state.bytes)
                put("total", state.total)
                if (state.etag == null) putNull("etag") else put("etag", state.etag)
                if (state.modified == null) putNull("modified") else put("modified", state.modified)
            }
        )
    }

    @Synchronized
    fun audioCheckpoint(id: Int, run: String?, state: TransferCheckpoint) {
        if (!owns(id, run)) throw TransferStopped()
        update(
            id,
            ContentValues().apply {
                put("audioBytes", state.bytes)
                put("audioTotal", state.total)
                if (state.etag == null) putNull("audioEtag") else put("audioEtag", state.etag)
                if (state.modified == null) putNull("audioModified") else put("audioModified", state.modified)
            }
        )
    }

    @Synchronized
    fun complete(id: Int) {
        val row = requireNotNull(row(id))
        val data = JSONObject(row.data.toString()).apply {
            remove("uri")
            remove("headers")
            remove("audioUri")
            remove("audioHeaders")
        }
        update(
            id,
            ContentValues().apply {
                put("status", "completed")
                put("data", data.toString())
                putNull("error")
                putNull("run")
            }
        )
    }

    @Synchronized
    fun remove(id: Int) {
        writableDatabase.delete("jobs", "id=?", arrayOf(id.toString()))
    }

    fun part(row: DownloadRow) = File(root, ".job-${row.id}.part")
    fun audioPart(row: DownloadRow) = File(root, ".job-${row.id}.audio.part")
    fun processed(row: DownloadRow) = File(root, ".job-${row.id}.processed.part")
    fun output(row: DownloadRow) = File(root, "job-${row.id}-${row.name}")

    fun snapshot(row: DownloadRow, liveMetrics: LiveTransferMetrics? = null): OfflineDownloadItem {
        val meta = row.data.optJSONObject("catalogue") ?: JSONObject()
        fun optMeta(key: String): String? =
            if (meta.has(key) && !meta.isNull(key)) meta.optString(key).takeIf { it.isNotBlank() } else null
        fun optMetaInt(key: String): Int? =
            if (meta.has(key) && !meta.isNull(key)) meta.optInt(key, -1).takeIf { it > 0 } else null
        val captionIds = buildList {
            val arr = meta.optJSONArray("captionTrackIds")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).takeIf { it.isNotBlank() }
                    if (v != null) add(v)
                }
            }
        }
        val processingMode = row.data.optString("processing")
        val isMux = processingMode == "mux-av"
        val isLive = row.status in setOf("downloading", "processing", "publishing")
        val videoBytes = if (isLive && liveMetrics?.hasStreamSnapshot == true) {
            maxOf(row.checkpoint.bytes, liveMetrics.videoBytes)
        } else {
            row.checkpoint.bytes
        }
        val videoTotal = if (row.checkpoint.total > 0L) {
            row.checkpoint.total
        } else if (isLive && liveMetrics?.hasStreamSnapshot == true && liveMetrics.videoTotal > 0L) {
            liveMetrics.videoTotal
        } else {
            row.checkpoint.total
        }
        val audioBytes = if (isLive && liveMetrics?.hasStreamSnapshot == true) {
            maxOf(row.audioCheckpoint.bytes, liveMetrics.audioBytes)
        } else {
            row.audioCheckpoint.bytes
        }
        val audioTotal = if (row.audioCheckpoint.total > 0L) {
            row.audioCheckpoint.total
        } else if (isLive && liveMetrics?.hasStreamSnapshot == true && liveMetrics.audioTotal > 0L) {
            liveMetrics.audioTotal
        } else {
            row.audioCheckpoint.total
        }
        val computed = DownloadProgressCalculator.compute(
            status = row.status,
            isMux = isMux,
            videoBytes = videoBytes,
            videoTotal = videoTotal,
            audioBytes = audioBytes,
            audioTotal = audioTotal
        )
        val liveSpeed = if (isLive) liveMetrics?.speedBytesPerSec ?: 0L else 0L
        val liveEta = if (isLive) liveMetrics?.etaSeconds else null
        val livePhase = if (isLive) liveMetrics?.phase else null
        val effectiveBytes = if (isLive && liveMetrics != null && !liveMetrics.hasStreamSnapshot && liveMetrics.bytes > computed.bytes) {
            liveMetrics.bytes
        } else {
            computed.bytes
        }
        val effectiveTotal = if (computed.total > 0L) computed.total else if (isLive) (liveMetrics?.total ?: -1L) else -1L
        val effectiveProgress = if (
            isLive && !isMux && row.status == "downloading" &&
            liveMetrics?.hasStreamSnapshot != true &&
            effectiveTotal > 0L && effectiveBytes > computed.bytes
        ) {
            (effectiveBytes.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 0.99f)
        } else {
            computed.progress
        }
        return OfflineDownloadItem(
            id = row.id,
            fileName = row.name,
            videoId = row.data.getString("videoId"),
            title = optMeta("title") ?: "Video ${row.data.getString("videoId")}",
            channel = optMeta("channel") ?: "",
            thumbnail = optMeta("thumbnail") ?: "",
            duration = optMeta("duration"),
            format = optMeta("format") ?: if (row.name.endsWith(".m4a")) "audio" else "mp4",
            mimeType = optMeta("mimeType"),
            status = row.status,
            progress = effectiveProgress,
            bytes = effectiveBytes,
            total = effectiveTotal,
            sizeBytes = if (row.status == "completed") row.outputSize else null,
            uri = if (row.status == "completed") Uri.fromFile(output(row)).toString() else null,
            error = row.error,
            nextRetryAt = row.nextRetry,
            processing = processingMode in setOf("extract-audio", "mux-av"),
            downloadedAt = meta.optLong("downloadedAt", 0L).coerceAtLeast(0L),
            resolutionHeight = optMetaInt("resolutionHeight"),
            audioBitrateKbps = optMetaInt("audioBitrateKbps"),
            audioLanguage = optMeta("audioLanguage"),
            audioTrackKey = optMeta("audioTrackKey"),
            audioTrackLabel = optMeta("audioTrackLabel"),
            hasCaptions = meta.optBoolean("hasCaptions", false),
            displayTitle = optMeta("displayTitle"),
            phase = livePhase,
            speedBytesPerSec = liveSpeed,
            etaSeconds = liveEta,
            targetFormatId = optMeta("targetFormatId"),
            includeCaptions = if (meta.has("includeCaptions")) meta.optBoolean("includeCaptions", true) else true,
            captionTrackIds = captionIds,
            saveComments = if (meta.has("saveComments")) meta.optBoolean("saveComments", true) else true,
            isIndeterminateProgress = computed.indeterminate
        )
    }
}
