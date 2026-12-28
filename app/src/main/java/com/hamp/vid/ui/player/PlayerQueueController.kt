package com.hamp.vid.ui.player

import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns queue hydration (playlists and offline downloads) and pure queue transition math.
 */
internal class PlayerQueueController(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val uiState: MutableStateFlow<PlayerUiState>,
    private val activeLocalUriProvider: () -> String?
) {

    data class QueueTransition(
        val target: QueuedVideoItem,
        val nextQueue: List<QueuedVideoItem>,
        val nextIndex: Int
    )

    suspend fun hydratePlaylistQueue(
        targetPlaylistId: String,
        requestedIndex: Int,
        initialId: String
    ) {
        val playlist = libraryRepository.getPlaylist(targetPlaylistId) ?: return
        val items = libraryRepository.getPlaylistItems(targetPlaylistId)
        if (items.isEmpty()) return
        val catalog = libraryRepository.videoCatalog.first()
        val historyById = libraryRepository.history.first().associateBy { it.videoId }
        val cur = uiState.value
        val hydrated = items.map { entry ->
            val vid = entry.videoId
            val meta = catalog[vid] ?: historyById[vid]?.let {
                LocalVideoMetadata(it.title, it.channel, it.thumbnail)
            }
            val existing = cur.queue.firstOrNull { it.videoId == vid }
            QueuedVideoItem(
                videoId = vid,
                title = meta?.title?.takeIf { it.isNotBlank() }
                    ?: existing?.title?.takeIf { it.isNotBlank() && it != "Loading video…" }
                    ?: "Video $vid",
                channel = meta?.channel?.takeIf { it.isNotBlank() } ?: existing?.channel.orEmpty(),
                thumbnail = meta?.thumbnail?.takeIf { it.isNotBlank() } ?: existing?.thumbnail.orEmpty(),
                localUri = existing?.localUri,
                durationLabel = existing?.durationLabel
            )
        }
        val currentId = uiState.value.videoId
        val idx = when {
            requestedIndex in hydrated.indices && hydrated[requestedIndex].videoId == initialId -> requestedIndex
            else -> hydrated.indexOfFirst { it.videoId == currentId }.takeIf { it >= 0 }
                ?: hydrated.indexOfFirst { it.videoId == initialId }.takeIf { it >= 0 }
                ?: 0
        }
        val hydratedIds = hydrated.mapTo(HashSet()) { it.videoId }
        uiState.update { stateNow ->
            val preservedExtras = stateNow.queue.filterNot { it.videoId in hydratedIds }
            val merged = hydrated + preservedExtras
            val resolvedIndex = when {
                requestedIndex in merged.indices && merged[requestedIndex].videoId == initialId -> requestedIndex
                else -> merged.indexOfFirst { it.videoId == stateNow.videoId }.takeIf { it >= 0 }
                    ?: merged.indexOfFirst { it.videoId == initialId }.takeIf { it >= 0 }
                    ?: idx
            }
            stateNow.copy(
                playlistId = playlist.id,
                playlistName = playlist.name,
                queue = merged,
                queueIndex = resolvedIndex
            )
        }
    }

    suspend fun hydrateOfflineQueue(initialId: String) {
        val downloadsList = downloadRepository.downloads.value.ifEmpty {
            withTimeoutOrNull(1500L) {
                downloadRepository.downloads.first { it.isNotEmpty() }
            }.orEmpty()
        }
        val completed = downloadsList.filter { it.status == "completed" && !it.uri.isNullOrBlank() }
        if (completed.size <= 1) return
        val hydrated = completed.map { item ->
            QueuedVideoItem(
                videoId = item.videoId,
                title = item.title.ifBlank { "Offline Video" },
                channel = item.channel,
                thumbnail = item.thumbnail,
                localUri = item.uri
            )
        }
        val hydratedIds = hydrated.mapTo(HashSet()) { it.videoId }
        val activeLocalUri = activeLocalUriProvider()
        uiState.update { stateNow ->
            val preservedExtras = stateNow.queue.filterNot { it.videoId in hydratedIds }
            val merged = hydrated + preservedExtras
            val resolvedIndex = merged.indexOfFirst {
                it.videoId == stateNow.videoId && (activeLocalUri == null || it.localUri == activeLocalUri)
            }.takeIf { it >= 0 }
                ?: merged.indexOfFirst { it.videoId == initialId }.takeIf { it >= 0 }
                ?: 0
            stateNow.copy(
                playlistName = stateNow.playlistName ?: "Offline Downloads",
                queue = merged,
                queueIndex = resolvedIndex
            )
        }
    }

    fun computeNext(cur: PlayerUiState): QueueTransition? {
        val target = cur.nextQueueItem ?: return null
        return when {
            cur.hasExplicitNext -> QueueTransition(target, cur.queue, cur.queueIndex + 1)
            cur.loopQueue && cur.queue.size > 1 -> QueueTransition(target, cur.queue, 0)
            else -> {
                val baseQueue = cur.queue.ifEmpty {
                    listOf(
                        QueuedVideoItem(
                            videoId = cur.videoId,
                            title = cur.title,
                            channel = cur.channel,
                            thumbnail = cur.thumbnail,
                            localUri = cur.localUri
                        )
                    )
                }
                val safeEnd = (cur.queueIndex + 1).coerceAtMost(baseQueue.size)
                QueueTransition(target, baseQueue.take(safeEnd) + target, safeEnd)
            }
        }
    }

    fun computePrevious(cur: PlayerUiState): QueueTransition? {
        val prevIdx = cur.queueIndex - 1
        val target = cur.queue.getOrNull(prevIdx) ?: return null
        return QueueTransition(target, cur.queue, prevIdx)
    }

    fun computeQueueIndex(cur: PlayerUiState, index: Int): QueueTransition? {
        if (index == cur.queueIndex) return null
        val target = cur.queue.getOrNull(index) ?: return null
        return QueueTransition(target, cur.queue, index)
    }

    fun computeRelated(cur: PlayerUiState, video: LiveVideo): QueueTransition? {
        if (video.id == cur.videoId) return null
        val existingIdx = cur.queue.indexOfFirst { it.videoId == video.id }
        if (existingIdx >= 0) {
            return QueueTransition(cur.queue[existingIdx], cur.queue, existingIdx)
        }
        val item = QueuedVideoItem(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            durationLabel = video.duration
        )
        val baseQueue = cur.queue.ifEmpty {
            listOf(
                QueuedVideoItem(
                    videoId = cur.videoId,
                    title = cur.title,
                    channel = cur.channel,
                    thumbnail = cur.thumbnail,
                    localUri = cur.localUri
                )
            )
        }
        val safeEnd = (cur.queueIndex + 1).coerceAtMost(baseQueue.size)
        val updatedQueue = baseQueue.take(safeEnd) + item + baseQueue.drop(safeEnd)
        return QueueTransition(item, updatedQueue, safeEnd)
    }

    fun removeAt(index: Int) {
        uiState.update { cur ->
            if (index !in cur.queue.indices || index == cur.queueIndex || cur.queue.size <= 1) {
                return@update cur
            }
            val updated = cur.queue.toMutableList().apply { removeAt(index) }
            val nextIdx = if (index < cur.queueIndex) (cur.queueIndex - 1).coerceAtLeast(0) else cur.queueIndex
            cur.copy(queue = updated, queueIndex = nextIdx.coerceIn(0, updated.lastIndex))
        }
    }

    data class QueueUpdate(
        val nextQueue: List<QueuedVideoItem>,
        val nextIndex: Int
    )

    private fun baseQueueFor(cur: PlayerUiState): List<QueuedVideoItem> =
        cur.queue.ifEmpty {
            listOf(
                QueuedVideoItem(
                    videoId = cur.videoId,
                    title = cur.title,
                    channel = cur.channel,
                    thumbnail = cur.thumbnail,
                    localUri = cur.localUri
                )
            )
        }

    fun computeInsertNext(cur: PlayerUiState, video: LiveVideo): QueueUpdate? {
        if (video.id.isBlank() || video.id == cur.videoId) return null
        val baseQueue = baseQueueFor(cur)
        val activeIdx = cur.queueIndex.coerceIn(0, baseQueue.lastIndex)
        val targetItem = QueuedVideoItem(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            durationLabel = video.duration
        )
        val existingIdx = baseQueue.indexOfFirst { it.videoId == video.id }
        if (existingIdx == activeIdx) return null
        if (existingIdx == activeIdx + 1) {
            return QueueUpdate(baseQueue, activeIdx)
        }
        val mutable = baseQueue.toMutableList()
        var adjustedActive = activeIdx
        if (existingIdx >= 0) {
            mutable.removeAt(existingIdx)
            if (existingIdx < adjustedActive) {
                adjustedActive = (adjustedActive - 1).coerceAtLeast(0)
            }
        }
        val insertAt = (adjustedActive + 1).coerceAtMost(mutable.size)
        mutable.add(insertAt, targetItem)
        return QueueUpdate(mutable, adjustedActive)
    }

    fun computeAppendLast(cur: PlayerUiState, video: LiveVideo): QueueUpdate? {
        if (video.id.isBlank() || video.id == cur.videoId) return null
        val baseQueue = baseQueueFor(cur)
        val activeIdx = cur.queueIndex.coerceIn(0, baseQueue.lastIndex)
        val targetItem = QueuedVideoItem(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            durationLabel = video.duration
        )
        val existingIdx = baseQueue.indexOfFirst { it.videoId == video.id }
        if (existingIdx == activeIdx) return null
        if (existingIdx == baseQueue.lastIndex) {
            return QueueUpdate(baseQueue, activeIdx)
        }
        val mutable = baseQueue.toMutableList()
        var adjustedActive = activeIdx
        if (existingIdx >= 0) {
            mutable.removeAt(existingIdx)
            if (existingIdx < adjustedActive) {
                adjustedActive = (adjustedActive - 1).coerceAtLeast(0)
            }
        }
        mutable.add(targetItem)
        return QueueUpdate(mutable, adjustedActive)
    }

    fun insertNext(video: LiveVideo): Boolean {
        var changed = false
        uiState.update { cur ->
            val update = computeInsertNext(cur, video) ?: return@update cur
            changed = true
            cur.copy(queue = update.nextQueue, queueIndex = update.nextIndex)
        }
        return changed
    }

    fun appendLast(video: LiveVideo): Boolean {
        var changed = false
        uiState.update { cur ->
            val update = computeAppendLast(cur, video) ?: return@update cur
            changed = true
            cur.copy(queue = update.nextQueue, queueIndex = update.nextIndex)
        }
        return changed
    }

    fun computeMoveItem(cur: PlayerUiState, fromIndex: Int, toIndex: Int): QueueUpdate? {
        if (fromIndex !in cur.queue.indices || toIndex !in cur.queue.indices || fromIndex == toIndex) {
            return null
        }
        val mutable = cur.queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val newActive = when {
            cur.queueIndex == fromIndex -> toIndex
            fromIndex < cur.queueIndex && toIndex >= cur.queueIndex -> cur.queueIndex - 1
            fromIndex > cur.queueIndex && toIndex <= cur.queueIndex -> cur.queueIndex + 1
            else -> cur.queueIndex
        }.coerceIn(0, mutable.lastIndex)
        return QueueUpdate(mutable, newActive)
    }

    fun moveItem(fromIndex: Int, toIndex: Int): Boolean {
        var changed = false
        uiState.update { cur ->
            val update = computeMoveItem(cur, fromIndex, toIndex) ?: return@update cur
            changed = true
            cur.copy(queue = update.nextQueue, queueIndex = update.nextIndex)
        }
        return changed
    }

    fun computeClearUpcoming(cur: PlayerUiState): QueueUpdate? {
        if (cur.queue.size <= 1) return null
        val activeIdx = cur.queueIndex.coerceIn(0, cur.queue.lastIndex)
        val activeItem = cur.queue[activeIdx]
        return QueueUpdate(listOf(activeItem), 0)
    }

    fun clearUpcoming(): Boolean {
        var changed = false
        uiState.update { cur ->
            val update = computeClearUpcoming(cur) ?: return@update cur
            changed = true
            cur.copy(queue = update.nextQueue, queueIndex = update.nextIndex)
        }
        return changed
    }

    fun appendAll(videos: List<LiveVideo>): Int {
        if (videos.isEmpty()) return 0
        var addedCount = 0
        uiState.update { cur ->
            val baseQueue = baseQueueFor(cur).toMutableList()
            val activeId = cur.videoId
            videos.forEach { video ->
                if (video.id.isNotBlank() && video.id != activeId && baseQueue.none { it.videoId == video.id }) {
                    baseQueue.add(
                        QueuedVideoItem(
                            videoId = video.id,
                            title = video.title,
                            channel = video.channel,
                            thumbnail = video.thumbnail,
                            durationLabel = video.duration
                        )
                    )
                    addedCount++
                }
            }
            if (addedCount == 0) cur else cur.copy(
                queue = baseQueue,
                queueIndex = cur.queueIndex.coerceIn(0, baseQueue.lastIndex)
            )
        }
        return addedCount
    }
}

