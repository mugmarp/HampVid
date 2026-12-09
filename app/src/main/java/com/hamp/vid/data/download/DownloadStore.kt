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
    val processing: Boolean
) {
    val fileSizeFormatted: String?
        get() {
            val bytesToShow = sizeBytes ?: total.takeIf { it > 0 } ?: return null
            return String.format(java.util.Locale.US, "%.1f MB", bytesToShow / (1024.0 * 1024.0))
        }
}

internal class DownloadStore(context: Context) : SQLiteOpenHelper(context, "hampvid_download_jobs.db", null, 1) {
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
                run TEXT,
                failures INTEGER NOT NULL DEFAULT 0,
                nextRetry INTEGER NOT NULL DEFAULT 0,
                error TEXT,
                outputSize INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported job database migration")
    }

    @Synchronized
    fun epoch(): Long = readableDatabase.rawQuery("SELECT epoch FROM control", null).use {
        it.moveToFirst()
        it.getLong(0)
    }

    @Synchronized
    fun advanceEpoch() {
        writableDatabase.execSQL("UPDATE control SET epoch=epoch+1")
    }

    @Synchronized
    private fun query(selection: String? = null, args: Array<String>? = null): List<DownloadRow> {
        val result = mutableListOf<DownloadRow>()
        readableDatabase.query("jobs", null, selection, args, null, null, "id DESC").use { c ->
            while (c.moveToNext()) {
                fun text(key: String): String = c.getString(c.getColumnIndexOrThrow(key))
                fun optText(key: String): String? {
                    val idx = c.getColumnIndexOrThrow(key)
                    return if (c.isNull(idx)) null else c.getString(idx)
                }
                fun number(key: String): Long = c.getLong(c.getColumnIndexOrThrow(key))
                result.add(
                    DownloadRow(
                        id = number("id").toInt(),
                        name = text("name"),
                        data = JSONObject(text("data")),
                        status = text("status"),
                        checkpoint = TransferCheckpoint(
                            bytes = number("bytes"),
                            total = number("total"),
                            etag = optText("etag"),
                            modified = optText("modified")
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
        return result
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
    fun complete(id: Int) {
        val row = requireNotNull(row(id))
        val data = JSONObject(row.data.toString()).apply {
            remove("uri")
            remove("headers")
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
    fun processed(row: DownloadRow) = File(root, ".job-${row.id}.processed.part")
    fun output(row: DownloadRow) = File(root, "job-${row.id}-${row.name}")

    fun snapshot(row: DownloadRow): OfflineDownloadItem {
        val meta = row.data.optJSONObject("catalogue") ?: JSONObject()
        fun optMeta(key: String): String? = if (meta.has(key) && !meta.isNull(key)) meta.optString(key).takeIf { it.isNotBlank() } else null
        val progress = when {
            row.status == "completed" -> 1f
            row.checkpoint.total > 0 -> (row.checkpoint.bytes.toFloat() / row.checkpoint.total).coerceIn(0f, 0.99f)
            else -> 0f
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
            progress = progress,
            bytes = row.checkpoint.bytes,
            total = row.checkpoint.total,
            sizeBytes = if (row.status == "completed") row.outputSize else null,
            uri = if (row.status == "completed") Uri.fromFile(output(row)).toString() else null,
            error = row.error,
            nextRetryAt = row.nextRetry,
            processing = row.data.optString("processing") == "extract-audio"
        )
    }
}
