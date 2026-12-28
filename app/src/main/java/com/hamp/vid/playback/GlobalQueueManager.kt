package com.hamp.vid.playback

import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * App-level pending queue so "Add to queue", "Play next", and "Play last" work even when
 * no active player session is currently open. When a player session starts, it consumes
 * these pending items via [consumeIntoPlayer].
 */
class GlobalQueueManager {
    private val _pendingQueue = MutableStateFlow<List<LiveVideo>>(emptyList())
    val pendingQueue: StateFlow<List<LiveVideo>> = _pendingQueue.asStateFlow()

    fun addToQueue(video: LiveVideo) = playLast(video)

    fun playNext(video: LiveVideo) {
        _pendingQueue.update { current ->
            val deduped = current.filterNot { it.id == video.id }
            listOf(video) + deduped
        }
    }

    fun playLast(video: LiveVideo) {
        _pendingQueue.update { current ->
            val deduped = current.filterNot { it.id == video.id }
            deduped + video
        }
    }

    fun removeAt(index: Int) {
        _pendingQueue.update { current ->
            if (index !in current.indices) current else current.toMutableList().apply { removeAt(index) }
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        _pendingQueue.update { current ->
            if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
                current
            } else {
                current.toMutableList().apply {
                    val moved = removeAt(fromIndex)
                    add(toIndex, moved)
                }
            }
        }
    }

    fun clear() {
        _pendingQueue.value = emptyList()
    }

    /**
     * Atomically drains the pending queue (excluding [activeVideoId] if already playing)
     * so the newly started player can append them after its active item.
     */
    fun consumeIntoPlayer(activeVideoId: String? = null): List<LiveVideo> {
        var drained: List<LiveVideo> = emptyList()
        _pendingQueue.update { current ->
            drained = if (activeVideoId == null) {
                current
            } else {
                current.filterNot { it.id == activeVideoId }
            }
            emptyList()
        }
        return drained
    }
}
