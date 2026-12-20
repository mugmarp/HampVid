package com.hamp.vid.data.db

import org.json.JSONArray
import org.json.JSONObject

data class BackupPlaylistEntry(
    val id: String,
    val name: String,
    val isPrivate: Boolean,
    val createdAt: Long,
    val videoIds: List<String>
)

data class BackupSubscriptionEntry(
    val channelId: String,
    val name: String,
    val thumbnail: String,
    val subscribedAt: Long
)

data class BackupVideoEntry(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val timestampMs: Long,
    val progress: Float = 0f
)

data class HampVidBackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long,
    val playlists: List<BackupPlaylistEntry>,
    val subscriptions: List<BackupSubscriptionEntry>,
    val likes: List<BackupVideoEntry>,
    val saves: List<BackupVideoEntry>,
    val history: List<BackupVideoEntry>
) {
    val totalItemCount: Int
        get() = playlists.size + subscriptions.size + likes.size + saves.size + history.size

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class BackupImportSummary(
    val playlistsMerged: Int,
    val subscriptionsMerged: Int,
    val likesMerged: Int,
    val savesMerged: Int,
    val historyMerged: Int
)

/**
 * Versioned org.json codec for zero-permission SAF local library backup & restore.
 */
object LocalBackupCodec {

    fun encodeBackup(payload: HampVidBackupPayload): String {
        val root = JSONObject().apply {
            put("app", "HampVid")
            put("schemaVersion", payload.schemaVersion)
            put("exportedAtMs", payload.exportedAtMs)
            put("playlists", JSONArray().apply {
                payload.playlists.forEach { pl ->
                    put(
                        JSONObject().apply {
                            put("id", pl.id)
                            put("name", pl.name)
                            put("isPrivate", pl.isPrivate)
                            put("createdAt", pl.createdAt)
                            put("videoIds", JSONArray().apply {
                                pl.videoIds.forEach { put(it) }
                            })
                        }
                    )
                }
            })
            put("subscriptions", JSONArray().apply {
                payload.subscriptions.forEach { sub ->
                    put(
                        JSONObject().apply {
                            put("channelId", sub.channelId)
                            put("name", sub.name)
                            put("thumbnail", sub.thumbnail)
                            put("subscribedAt", sub.subscribedAt)
                        }
                    )
                }
            })
            put("likes", encodeVideoList(payload.likes, includeProgress = false))
            put("saves", encodeVideoList(payload.saves, includeProgress = false))
            put("history", encodeVideoList(payload.history, includeProgress = true))
        }
        return root.toString(2)
    }

    fun decodeBackup(rawJson: String): Result<HampVidBackupPayload> = runCatching {
        require(rawJson.isNotBlank()) { "Backup file is empty." }
        val root = JSONObject(rawJson)
        val version = root.optInt("schemaVersion", -1)
        require(version == HampVidBackupPayload.CURRENT_SCHEMA_VERSION) {
            if (version > HampVidBackupPayload.CURRENT_SCHEMA_VERSION) {
                "Backup format v$version requires a newer version of HampVid."
            } else {
                "This file is not a valid HampVid backup."
            }
        }
        val playlistsArr = root.optJSONArray("playlists") ?: JSONArray()
        val playlists = buildList(playlistsArr.length()) {
            for (i in 0 until playlistsArr.length()) {
                val obj = playlistsArr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                if (id.isBlank() || name.isBlank()) continue
                val videoIdsArr = obj.optJSONArray("videoIds") ?: JSONArray()
                val videoIds = buildList(videoIdsArr.length()) {
                    for (j in 0 until videoIdsArr.length()) {
                        val vid = videoIdsArr.optString(j).trim()
                        if (vid.isNotBlank()) add(vid)
                    }
                }.distinct()
                add(
                    BackupPlaylistEntry(
                        id = id,
                        name = name,
                        isPrivate = obj.optBoolean("isPrivate", true),
                        createdAt = obj.optLong("createdAt", 1L).coerceAtLeast(1L),
                        videoIds = videoIds
                    )
                )
            }
        }

        val subsArr = root.optJSONArray("subscriptions") ?: JSONArray()
        val subscriptions = buildList(subsArr.length()) {
            for (i in 0 until subsArr.length()) {
                val obj = subsArr.optJSONObject(i) ?: continue
                val channelId = obj.optString("channelId").trim()
                if (channelId.isBlank()) continue
                add(
                    BackupSubscriptionEntry(
                        channelId = channelId,
                        name = obj.optString("name").trim().ifBlank { channelId },
                        thumbnail = obj.optString("thumbnail"),
                        subscribedAt = obj.optLong("subscribedAt", 1L).coerceAtLeast(1L)
                    )
                )
            }
        }

        HampVidBackupPayload(
            schemaVersion = version,
            exportedAtMs = root.optLong("exportedAtMs", 0L),
            playlists = playlists,
            subscriptions = subscriptions,
            likes = decodeVideoList(root.optJSONArray("likes")),
            saves = decodeVideoList(root.optJSONArray("saves")),
            history = decodeVideoList(root.optJSONArray("history"))
        )
    }

    private fun encodeVideoList(items: List<BackupVideoEntry>, includeProgress: Boolean): JSONArray =
        JSONArray().apply {
            items.forEach { item ->
                put(
                    JSONObject().apply {
                        put("videoId", item.videoId)
                        put("title", item.title)
                        put("channel", item.channel)
                        put("thumbnail", item.thumbnail)
                        put("timestampMs", item.timestampMs)
                        if (includeProgress) {
                            put("progress", item.progress.coerceIn(0f, 1f).toDouble())
                        }
                    }
                )
            }
        }

    private fun decodeVideoList(array: JSONArray?): List<BackupVideoEntry> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val videoId = obj.optString("videoId").trim()
                if (videoId.isBlank()) continue
                val rawProgress = obj.optDouble("progress", 0.0).toFloat()
                val safeProgress = if (rawProgress.isFinite()) rawProgress.coerceIn(0f, 1f) else 0f
                add(
                    BackupVideoEntry(
                        videoId = videoId,
                        title = obj.optString("title"),
                        channel = obj.optString("channel"),
                        thumbnail = obj.optString("thumbnail"),
                        timestampMs = obj.optLong("timestampMs", 1L).coerceAtLeast(1L),
                        progress = safeProgress
                    )
                )
            }
        }
    }
}
