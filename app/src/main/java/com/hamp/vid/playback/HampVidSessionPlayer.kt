package com.hamp.vid.playback

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArraySet

@OptIn(UnstableApi::class)
data class PlayerRuntimeSnapshot(
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val isBuffering: Boolean = false,
    val posterVisible: Boolean = true,
    val hasVideoTrack: Boolean = true,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val cachedRanges: List<Pair<Float, Float>> = emptyList(),
    val tracksGeneration: Int = 0,
    val useCompatibilityRenderer: Boolean = false
)

@OptIn(UnstableApi::class)
class HampVidSessionPlayer(
    private val delegatePlayer: Player,
    private val canSkipPrevious: () -> Boolean,
    private val canSkipNext: () -> Boolean,
    private val onSkipPrevious: () -> Unit,
    private val onSkipNext: () -> Unit
) : ForwardingPlayer(delegatePlayer) {

    private val registeredListeners = CopyOnWriteArraySet<Player.Listener>()
    private val listenerWrappers = IdentityHashMap<Player.Listener, Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        if (registeredListeners.add(listener)) {
            val wrapped = object : Player.Listener by listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    listener.onEvents(this@HampVidSessionPlayer, events)
                }

                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                    // Always advertise queue Next/Previous commands instead of raw single-item ExoPlayer commands
                    listener.onAvailableCommandsChanged(this@HampVidSessionPlayer.availableCommands)
                }
            }
            synchronized(listenerWrappers) {
                listenerWrappers[listener] = wrapped
            }
            delegatePlayer.addListener(wrapped)
        }
    }

    override fun removeListener(listener: Player.Listener) {
        registeredListeners.remove(listener)
        val wrapped = synchronized(listenerWrappers) { listenerWrappers.remove(listener) }
        if (wrapped != null) {
            delegatePlayer.removeListener(wrapped)
        } else {
            delegatePlayer.removeListener(listener)
        }
    }

    fun notifyCommandsChanged() {
        val cmds = availableCommands
        registeredListeners.forEach { listener ->
            listener.onAvailableCommandsChanged(cmds)
        }
    }

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        COMMAND_SEEK_TO_NEXT,
        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> canSkipNext()
        COMMAND_SEEK_TO_PREVIOUS,
        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> canSkipPrevious() || super.isCommandAvailable(command)
        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon()
        if (canSkipNext()) {
            builder.add(COMMAND_SEEK_TO_NEXT)
            builder.add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            builder.remove(COMMAND_SEEK_TO_NEXT)
            builder.remove(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        if (canSkipPrevious() || currentPosition > 0L) {
            builder.add(COMMAND_SEEK_TO_PREVIOUS)
            builder.add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        return builder.build()
    }

    override fun hasNextMediaItem(): Boolean = canSkipNext()

    override fun hasPreviousMediaItem(): Boolean = canSkipPrevious()

    override fun seekToNext() {
        if (canSkipNext()) onSkipNext()
    }

    override fun seekToNextMediaItem() {
        if (canSkipNext()) onSkipNext()
    }

    override fun seekToPrevious() {
        if (currentPosition > 5_000L || !canSkipPrevious()) {
            seekTo(0L)
        } else {
            onSkipPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (canSkipPrevious()) {
            onSkipPrevious()
        } else {
            seekTo(0L)
        }
    }
}

internal fun isLikelyAudioOnlyUri(uri: String?): Boolean {
    if (uri.isNullOrBlank()) return false
    val clean = uri.substringBefore('?').substringBefore('#').lowercase()
    return clean.endsWith(".m4a") ||
        clean.endsWith(".mp3") ||
        clean.endsWith(".aac") ||
        clean.endsWith(".ogg") ||
        clean.endsWith(".opus") ||
        clean.endsWith(".flac") ||
        clean.endsWith(".wav")
}
