package com.hamp.vid.ui.player

import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import com.hamp.vid.R
import kotlin.math.roundToInt

internal object PlayerPipActions {
    const val ACTION_PIP_CONTROL = "com.hamp.vid.ACTION_PIP_CONTROL"
    const val EXTRA_CONTROL_TYPE = "extra_control_type"

    const val CONTROL_PLAY_PAUSE = 1
    const val CONTROL_NEXT = 2
    const val CONTROL_PREVIOUS = 3
    const val CONTROL_REWIND = 4
    const val CONTROL_FORWARD = 5
}

internal object PlayerPipMath {
    private const val MIN_ASPECT_RATIO = 0.42f // Strictly above Android's 1 / 2.39 (~0.4184f) limit
    private const val MAX_ASPECT_RATIO = 2.38f // Strictly below Android's 2.39f limit

    fun clampPipAspectRatio(videoWidth: Int, videoHeight: Int): Rational {
        if (videoWidth <= 0 || videoHeight <= 0) return Rational(16, 9)
        val raw = videoWidth.toFloat() / videoHeight.toFloat()
        val clamped = raw.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        return if (clamped == raw) {
            Rational(videoWidth, videoHeight)
        } else {
            Rational((clamped * 1000f).roundToInt(), 1000)
        }
    }

    fun canEnterPipManually(
        pipSupported: Boolean,
        hasActivePlayer: Boolean,
        hasActiveSource: Boolean,
        hasVideoTrack: Boolean = true,
        hasPlaybackError: Boolean
    ): Boolean = pipSupported && hasActivePlayer && hasActiveSource && hasVideoTrack && !hasPlaybackError

    fun canAutoEnterPip(
        pipSupported: Boolean,
        autoEnterPipEnabled: Boolean,
        isPlaying: Boolean,
        hasActivePlayer: Boolean,
        hasActiveSource: Boolean,
        hasVideoTrack: Boolean = true,
        hasPlaybackError: Boolean,
        anyModalOpen: Boolean
    ): Boolean = pipSupported &&
        autoEnterPipEnabled &&
        isPlaying &&
        hasActivePlayer &&
        hasActiveSource &&
        hasVideoTrack &&
        !hasPlaybackError &&
        !anyModalOpen
}

internal fun Context.isPipSupported(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

internal fun Context.isPipPermissionAllowed(): Boolean {
    if (!isPipSupported()) return false
    val appOps = getSystemService(AppOpsManager::class.java) ?: return true
    return runCatching {
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                Process.myUid(),
                packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
    }.getOrDefault(true)
}

internal fun Context.openPipSettings() {
    val packageUri = Uri.fromParts("package", packageName, null)
    val pipIntent = Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", packageUri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val opened = runCatching {
        startActivity(pipIntent)
    }.isSuccess
    if (!opened) {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(fallback) }
    }
}

internal fun buildPipParams(
    context: Context,
    videoWidth: Int,
    videoHeight: Int,
    sourceRectHint: Rect?,
    autoEnterEnabled: Boolean,
    isPlaying: Boolean,
    hasQueueNavigation: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    isSeekable: Boolean,
    seekIntervalSeconds: Int = 10
): PictureInPictureParams {
    val safeSeekSeconds = seekIntervalSeconds.coerceAtLeast(1)
    val actions = buildList {
        if (hasQueueNavigation) {
            if (hasPrevious) {
                add(
                    createPipRemoteAction(
                        context = context,
                        iconRes = android.R.drawable.ic_media_previous,
                        titleRes = R.string.pip_action_previous,
                        controlType = PlayerPipActions.CONTROL_PREVIOUS
                    )
                )
            }
        } else if (isSeekable) {
            add(
                createPipRemoteAction(
                    context = context,
                    iconRes = android.R.drawable.ic_media_rew,
                    titleRes = R.string.pip_action_rewind,
                    controlType = PlayerPipActions.CONTROL_REWIND,
                    formatArg = safeSeekSeconds
                )
            )
        }

        add(
            createPipRemoteAction(
                context = context,
                iconRes = if (isPlaying) {
                    android.R.drawable.ic_media_pause
                } else {
                    android.R.drawable.ic_media_play
                },
                titleRes = if (isPlaying) R.string.pip_action_pause else R.string.pip_action_play,
                controlType = PlayerPipActions.CONTROL_PLAY_PAUSE
            )
        )

        if (hasQueueNavigation) {
            if (hasNext) {
                add(
                    createPipRemoteAction(
                        context = context,
                        iconRes = android.R.drawable.ic_media_next,
                        titleRes = R.string.pip_action_next,
                        controlType = PlayerPipActions.CONTROL_NEXT
                    )
                )
            }
        } else if (isSeekable) {
            add(
                createPipRemoteAction(
                    context = context,
                    iconRes = android.R.drawable.ic_media_ff,
                    titleRes = R.string.pip_action_forward,
                    controlType = PlayerPipActions.CONTROL_FORWARD,
                    formatArg = safeSeekSeconds
                )
            )
        }
    }

    return PictureInPictureParams.Builder()
        .setAspectRatio(PlayerPipMath.clampPipAspectRatio(videoWidth, videoHeight))
        .setActions(actions)
        .apply {
            if (sourceRectHint != null && sourceRectHint.width() > 0 && sourceRectHint.height() > 0) {
                setSourceRectHint(sourceRectHint)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setAutoEnterEnabled(autoEnterEnabled)
                setSeamlessResizeEnabled(true)
            }
        }
        .build()
}

private fun createPipRemoteAction(
    context: Context,
    iconRes: Int,
    titleRes: Int,
    controlType: Int,
    formatArg: Int? = null
): RemoteAction {
    val label = if (formatArg != null) {
        context.getString(titleRes, formatArg)
    } else {
        context.getString(titleRes)
    }
    val intent = Intent(PlayerPipActions.ACTION_PIP_CONTROL)
        .setPackage(context.packageName)
        .putExtra(PlayerPipActions.EXTRA_CONTROL_TYPE, controlType)
    val pendingIntent = PendingIntent.getBroadcast(
        context,
        controlType,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    return RemoteAction(
        Icon.createWithResource(context, iconRes),
        label,
        label,
        pendingIntent
    )
}

@Composable
internal fun rememberPipModeState(
    activity: ComponentActivity?,
    onPipModeChanged: (Boolean) -> Unit
): Boolean {
    var inPip by remember(activity) {
        mutableStateOf(activity?.isInPictureInPictureMode == true)
    }
    val currentCallback by rememberUpdatedState(onPipModeChanged)
    DisposableEffect(activity) {
        if (activity == null) return@DisposableEffect onDispose {}
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            inPip = info.isInPictureInPictureMode
            currentCallback(info.isInPictureInPictureMode)
        }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(listener)
        }
    }
    return inPip
}

@Composable
internal fun PipControlBroadcastEffect(
    enabled: Boolean,
    context: Context,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRewind: () -> Unit,
    onForward: () -> Unit
) {
    val curPlayPause by rememberUpdatedState(onPlayPause)
    val curNext by rememberUpdatedState(onNext)
    val curPrevious by rememberUpdatedState(onPrevious)
    val curRewind by rememberUpdatedState(onRewind)
    val curForward by rememberUpdatedState(onForward)

    DisposableEffect(enabled, context) {
        if (!enabled) return@DisposableEffect onDispose {}
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != PlayerPipActions.ACTION_PIP_CONTROL) return
                when (intent.getIntExtra(PlayerPipActions.EXTRA_CONTROL_TYPE, -1)) {
                    PlayerPipActions.CONTROL_PLAY_PAUSE -> curPlayPause()
                    PlayerPipActions.CONTROL_NEXT -> curNext()
                    PlayerPipActions.CONTROL_PREVIOUS -> curPrevious()
                    PlayerPipActions.CONTROL_REWIND -> curRewind()
                    PlayerPipActions.CONTROL_FORWARD -> curForward()
                }
            }
        }
        val filter = IntentFilter(PlayerPipActions.ACTION_PIP_CONTROL)
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
}
