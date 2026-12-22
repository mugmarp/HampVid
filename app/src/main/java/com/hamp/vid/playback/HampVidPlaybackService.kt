package com.hamp.vid.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.hamp.vid.HampVidApplication
import com.hamp.vid.MainActivity

@OptIn(UnstableApi::class)
class HampVidPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val sessionPlayer = HampVidPlaybackHost.ensureEngineForService(this)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionPendingIntent = PendingIntent.getActivity(
            this,
            1001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setId("hampvid_background_session")
            .setSessionActivity(sessionPendingIntent)
            .build()

        HampVidPlaybackHost.setSessionPlayerCallback { updatedPlayer ->
            mediaSession?.player = updatedPlayer
            updatedPlayer.notifyCommandsChanged()
        }
        sessionPlayer.notifyCommandsChanged()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val app = applicationContext as? HampVidApplication
        val bgEnabled = app?.playbackPreferences?.backgroundPlayback?.value == true
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || !bgEnabled) {
            HampVidPlaybackHost.releaseAll()
            stopSelf()
        }
    }

    override fun onDestroy() {
        HampVidPlaybackHost.setSessionPlayerCallback(null)
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
