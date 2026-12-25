package com.hamp.vid.data.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.hamp.vid.MainActivity
import com.hamp.vid.data.network.AndroidNetworkPolicy
import com.hamp.vid.domain.DownloadsHubLogic
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NativeDownloadService : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private val downloads by lazy { NativeDownloads.get(applicationContext) }

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.jobId - 710000
        val row = downloads.store.row(id) ?: return false
        if (row.status in listOf("paused", "completed", "failed", "cancelled", "needs-source")) return false
        val work = RunningTransfer()
        if (downloads.running.putIfAbsent(id, work) != null) {
            return false
        }
        // Call setNotification synchronously on API 34+ without acquiring row locks or SQLite on the main thread.
        postNotificationImmediate(params, row, "Preparing download", ongoing = true, work = work)
        executor.execute {
            work.thread = Thread.currentThread()
            var retry = false
            var ownedRun = row.run
            val retryBudget = InlineRetryBudget()
            try {
                while (!work.stopped.get()) {
                    val latestRow = downloads.store.row(id) ?: break
                    if (latestRow.status in listOf("paused", "completed", "failed", "cancelled", "needs-source")) {
                        retry = false
                        break
                    }
                    val delay = (latestRow.nextRetry - System.currentTimeMillis()).coerceAtLeast(0)
                    if (retry || delay > 0) {
                        if (!retryBudget.take(delay)) {
                            retry = true
                            break
                        }
                        notify(params, latestRow, "Waiting to retry", ongoing = true, work = work, indeterminate = true, actionMode = NotificationActionMode.ACTIVE)
                        if (delay > 0) Thread.sleep(delay)
                        if (work.stopped.get()) {
                            retry = false
                            break
                        }
                    }
                    retry = false
                    var runToken: String? = null
                    var activeStageUri: String? = null
                    var activeStageLabel = "video"
                    try {
                        if (downloads.recoverPublication(id) { !work.stopped.get() }) {
                            when (downloads.store.row(id)?.status) {
                                "completed" -> notify(params, latestRow, "Ready offline", ongoing = false, work = work, isAlert = true)
                                "failed" -> notify(params, latestRow, "Recovered media needs retry in HampVid", ongoing = false, work = work, isAlert = true, actionMode = NotificationActionMode.ERROR)
                            }
                            return@execute
                        }
                        val profile = runCatching {
                            AndroidNetworkPolicy.currentProfile(applicationContext)
                        }.getOrNull()
                        if (profile?.isOffline == true) {
                            downloads.withItemLock(latestRow.name) {
                                if (!work.stopped.get()) {
                                    downloads.store.state(id, "waiting-network", "Waiting for network…")
                                }
                            }
                            downloads.notifyChanged()
                            notify(params, latestRow, "Waiting for network", ongoing = true, work = work, indeterminate = true, actionMode = NotificationActionMode.ACTIVE)
                            retry = true
                            break
                        }
                        val isMetered = profile?.isMetered ?: false
                        when (downloads.tryAcquireTransferSlot(id, isMetered)) {
                            DownloadGateDecision.WAIT_UNMETERED -> {
                                downloads.withItemLock(latestRow.name) {
                                    if (!work.stopped.get()) {
                                        downloads.store.state(id, "waiting-network", "Waiting for Wi-Fi…")
                                    }
                                }
                                downloads.notifyChanged()
                                notify(params, latestRow, "Waiting for Wi-Fi", ongoing = true, work = work, indeterminate = true, actionMode = NotificationActionMode.ACTIVE)
                                retry = true
                                break
                            }
                            DownloadGateDecision.WAIT_SLOT -> {
                                downloads.withItemLock(latestRow.name) {
                                    if (!work.stopped.get()) {
                                        downloads.store.update(
                                            id,
                                            ContentValues().apply {
                                                put("status", "queued")
                                                put("error", "Waiting for download slot…")
                                                put("nextRetry", System.currentTimeMillis() + 10_000L)
                                            }
                                        )
                                    }
                                }
                                downloads.notifyChanged()
                                retry = true
                                break
                            }
                            DownloadGateDecision.ALLOW -> Unit
                        }
                        val current = downloads.withItemLock(latestRow.name) {
                            val snapshot = requireNotNull(downloads.store.row(id))
                            if (work.stopped.get() || snapshot.status in listOf("paused", "cancelled", "completed")) {
                                throw TransferStopped()
                            }
                            downloads.store.begin(id)
                        }
                        downloads.notifyChanged()
                        runToken = current.run
                        ownedRun = current.run
                        val saved = current.checkpoint
                        val data = current.data
                        val processing = data.optString("processing")
                        val alreadyTransferred = saved.total > 0 && saved.bytes == saved.total &&
                            downloads.store.part(current).length() == saved.total
                        val expiry = data.optDouble("expiresAt", Double.POSITIVE_INFINITY)
                        if (!alreadyTransferred && expiry.isFinite() && expiry <= System.currentTimeMillis() + 5000) {
                            throw SourceRequired(403)
                        }
                        val videoUri = data.getString("uri")
                        activeStageUri = videoUri
                        activeStageLabel = if (processing == "extract-audio" || data.optJSONObject("catalogue")?.optString("format") == "audio") "audio" else "video"
                        val storedVideoHeaders = jsonObjectToStringMap(data.optJSONObject("headers"))
                        val headers = buildRequestHeaders(videoUri, storedVideoHeaders)
                        val source = TransferSource(
                            url = videoUri,
                            headers = headers,
                            expectedBytes = data.optLong("expectedBytes", -1),
                            mime = data.optString("expectedMimeType").takeIf { it.isNotBlank() && it != "null" }
                        )
                        var latestVideoState = saved
                        val initialAudioExpectedBytes = data.optLong("audioExpectedBytes", -1L)
                        var latestAudioState = if (processing == "mux-av" && current.audioCheckpoint.total <= 0L && initialAudioExpectedBytes > 0L) {
                            current.audioCheckpoint.copy(total = initialAudioExpectedBytes)
                        } else {
                            current.audioCheckpoint
                        }
                        var lastNotifyAtMs = 0L
                        var lastNotifyPercent = -2

                        var lastProgressEmitAtMs = 0L

                        fun currentProgress(): Pair<Int?, String> {
                            val computed = DownloadProgressCalculator.compute(
                                status = "downloading",
                                isMux = processing == "mux-av",
                                videoBytes = latestVideoState.bytes,
                                videoTotal = latestVideoState.total,
                                audioBytes = latestAudioState.bytes,
                                audioTotal = latestAudioState.total
                            )
                            val pct = if (computed.indeterminate) {
                                null
                            } else {
                                (computed.progress * 100f).toInt().coerceIn(0, 100)
                            }
                            val metricsSnap = downloads.metrics.snapshot(id)
                            val text = DownloadsHubLogic.formatNotificationProgress(
                                percent = pct,
                                bytesDownloaded = computed.bytes,
                                speedBytesPerSec = metricsSnap?.speedBytesPerSec ?: 0L,
                                etaSeconds = metricsSnap?.etaSeconds
                            )
                            return pct to text
                        }

                        fun recordLiveProgress(phase: String, videoBytes: Long, videoTotal: Long, audioBytes: Long, audioTotal: Long) {
                            val effectiveAudioTotal = if (processing == "mux-av" && audioTotal <= 0L && initialAudioExpectedBytes > 0L) {
                                initialAudioExpectedBytes
                            } else {
                                audioTotal
                            }
                            val computed = DownloadProgressCalculator.compute(
                                status = "downloading",
                                isMux = processing == "mux-av",
                                videoBytes = videoBytes,
                                videoTotal = videoTotal,
                                audioBytes = audioBytes,
                                audioTotal = effectiveAudioTotal
                            )
                            downloads.metrics.recordStreamBytes(
                                jobId = id,
                                phase = phase,
                                videoBytes = videoBytes,
                                videoTotal = videoTotal,
                                audioBytes = audioBytes,
                                audioTotal = effectiveAudioTotal,
                                combinedBytes = computed.bytes,
                                combinedTotal = computed.total
                            )
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastProgressEmitAtMs >= 350L) {
                                lastProgressEmitAtMs = now
                                downloads.notifyChanged()
                            }
                        }

                        fun postProgressThrottled(force: Boolean = false) {
                            val now = SystemClock.elapsedRealtime()
                            val (pct, text) = currentProgress()
                            val pctChanged = (pct ?: -1) != lastNotifyPercent
                            if (!force && !pctChanged && (now - lastNotifyAtMs) < PROGRESS_NOTIFY_INTERVAL_MS) return
                            if (!force && (now - lastNotifyAtMs) < 350L) return
                            lastNotifyAtMs = now
                            lastNotifyPercent = pct ?: -1
                            notify(
                                params = params,
                                row = current,
                                text = text,
                                ongoing = true,
                                work = work,
                                progressPercent = pct,
                                indeterminate = pct == null,
                                actionMode = NotificationActionMode.ACTIVE
                            )
                        }

                        downloads.metrics.setPhase(id, activeStageLabel)
                        latestVideoState = work.engine.transfer(
                            source = source,
                            file = downloads.store.part(current),
                            saved = saved,
                            active = { !work.stopped.get() && !Thread.currentThread().isInterrupted },
                            checkpoint = { state ->
                                latestVideoState = state
                                downloads.store.checkpoint(id, current.run, state)
                                recordLiveProgress(
                                    phase = activeStageLabel,
                                    videoBytes = state.bytes,
                                    videoTotal = state.total,
                                    audioBytes = latestAudioState.bytes,
                                    audioTotal = latestAudioState.total
                                )
                                downloads.notifyChanged()
                                postProgressThrottled()
                            },
                            onProgress = { bytes, total ->
                                latestVideoState = latestVideoState.copy(bytes = bytes, total = total)
                                recordLiveProgress(
                                    phase = activeStageLabel,
                                    videoBytes = bytes,
                                    videoTotal = total,
                                    audioBytes = latestAudioState.bytes,
                                    audioTotal = latestAudioState.total
                                )
                                postProgressThrottled()
                            },
                            rateLimiter = downloads.sharedRateLimiter
                        )
                        if (work.stopped.get()) throw TransferStopped()

                        if (processing == "mux-av") {
                            val audioPartFile = downloads.store.audioPart(current)
                            val savedAudio = current.audioCheckpoint
                            val alreadyAudioTransferred = savedAudio.total > 0 && savedAudio.bytes == savedAudio.total &&
                                audioPartFile.length() == savedAudio.total
                            val audioExpiry = data.optDouble("audioExpiresAt", Double.POSITIVE_INFINITY)
                            val audioUri = data.getString("audioUri")
                            activeStageUri = audioUri
                            activeStageLabel = "audio"
                            if (!alreadyAudioTransferred && audioExpiry.isFinite() && audioExpiry <= System.currentTimeMillis() + 5000) {
                                throw SourceRequired(403)
                            }
                            val storedAudioHeaders = jsonObjectToStringMap(data.optJSONObject("audioHeaders"))
                            val audioHeaders = buildRequestHeaders(audioUri, storedAudioHeaders)
                            val audioSource = TransferSource(
                                url = audioUri,
                                headers = audioHeaders,
                                expectedBytes = data.optLong("audioExpectedBytes", -1),
                                mime = data.optString("audioExpectedMimeType").takeIf { it.isNotBlank() && it != "null" }
                            )
                            downloads.metrics.setPhase(id, "audio")
                            latestAudioState = work.engine.transfer(
                                source = audioSource,
                                file = audioPartFile,
                                saved = savedAudio,
                                active = { !work.stopped.get() && !Thread.currentThread().isInterrupted },
                                checkpoint = { audioState ->
                                    latestAudioState = audioState
                                    downloads.store.audioCheckpoint(id, current.run, audioState)
                                    recordLiveProgress(
                                        phase = "audio",
                                        videoBytes = latestVideoState.bytes,
                                        videoTotal = latestVideoState.total,
                                        audioBytes = audioState.bytes,
                                        audioTotal = audioState.total
                                    )
                                    downloads.notifyChanged()
                                    postProgressThrottled()
                                },
                                onProgress = { bytes, total ->
                                    latestAudioState = latestAudioState.copy(bytes = bytes, total = total)
                                    recordLiveProgress(
                                        phase = "audio",
                                        videoBytes = latestVideoState.bytes,
                                        videoTotal = latestVideoState.total,
                                        audioBytes = bytes,
                                        audioTotal = total
                                    )
                                    postProgressThrottled()
                                },
                                rateLimiter = downloads.sharedRateLimiter
                            )
                            if (work.stopped.get()) throw TransferStopped()
                        }

                        var publish = downloads.store.part(current)
                        if (processing == "extract-audio" || processing == "mux-av") {
                            downloads.withItemLock(latestRow.name) {
                                if (work.stopped.get() || !downloads.store.owns(id, current.run)) {
                                    throw TransferStopped()
                                }
                                downloads.store.state(id, "processing")
                            }
                            downloads.metrics.setPhase(id, "muxing")
                            downloads.notifyChanged()
                            val statusText = if (processing == "mux-av") "Muxing video and audio" else "Processing audio"
                            notify(params, current, statusText, ongoing = true, work = work, indeterminate = true, actionMode = NotificationActionMode.ACTIVE)
                            val output = downloads.store.processed(current)
                            check(!output.exists() || output.delete()) { "Could not reset temporary media." }
                            if (processing == "mux-av") {
                                PlatformVideoAudioMuxer.muxVideoAndAudio(
                                    videoFile = downloads.store.part(current),
                                    audioFile = downloads.store.audioPart(current),
                                    output = output,
                                    active = { !work.stopped.get() && !Thread.currentThread().isInterrupted }
                                )
                            } else {
                                PlatformAudioProcessor.extractAudio(publish, output)
                            }
                            publish = output
                        }
                        if (processing != "extract-audio" && processing != "mux-av") {
                            downloads.withItemLock(latestRow.name) {
                                if (work.stopped.get() || !downloads.store.owns(id, current.run)) {
                                    throw TransferStopped()
                                }
                                downloads.store.state(id, "processing")
                            }
                        }
                        downloads.metrics.setPhase(id, "validating")
                        downloads.notifyChanged()
                        notify(params, current, "Validating file", ongoing = true, work = work, indeterminate = true, actionMode = NotificationActionMode.NONE)
                        MediaValidation.check(
                            publish,
                            data.optJSONObject("catalogue")?.optString("format") == "audio",
                            data.optJSONObject("catalogue")?.optString("mimeType")
                        )
                        if (work.stopped.get()) throw TransferStopped()
                        FileOutputStream(publish, true).use { it.fd.sync() }
                        downloads.metrics.setPhase(id, "publishing")
                        downloads.withItemLock(latestRow.name) {
                            if (work.stopped.get() || !downloads.store.owns(id, current.run)) {
                                throw TransferStopped()
                            }
                            downloads.store.update(
                                id,
                                ContentValues().apply {
                                    put("status", "publishing")
                                    put("outputSize", publish.length())
                                }
                            )
                            val target = downloads.store.output(current)
                            check(!target.exists()) { "A published output already exists." }
                            check(publish.renameTo(target)) { "Could not publish offline media." }
                            downloads.store.complete(id)
                        }
                        downloads.metrics.clear(id)
                        downloads.notifyChanged()
                        downloads.store.part(current).delete()
                        downloads.store.audioPart(current).delete()
                        downloads.store.processed(current).delete()
                        notify(params, current, "Ready offline", ongoing = false, work = work, isAlert = true, actionMode = NotificationActionMode.NONE)
                    } catch (_: TransferStopped) {
                        // Control operations own state.
                    } catch (error: SourceRequired) {
                        val clientTag = extractClientTag(activeStageUri)
                        val clientPart = clientTag?.let { ", client $it" }.orEmpty()
                        val detailMsg = "Media link refused or expired (HTTP ${error.status}, $activeStageLabel$clientPart). Tap Retry to refresh."
                        Log.w("HampVidDownload", "job=$id source required status=${error.status} stage=$activeStageLabel client=${clientTag ?: "unknown"}")
                        downloads.withItemLock(latestRow.name) {
                            if (!work.stopped.get() && downloads.store.owns(id, runToken)) {
                                downloads.store.state(id, "needs-source", detailMsg)
                                downloads.notifyChanged()
                                notify(
                                    params = params,
                                    row = latestRow,
                                    text = "Link expired or refused (HTTP ${error.status}). Tap Retry.",
                                    ongoing = false,
                                    work = work,
                                    isAlert = true,
                                    actionMode = NotificationActionMode.ERROR
                                )
                            }
                        }
                    } catch (error: NetworkFailure) {
                        downloads.withItemLock(latestRow.name) {
                            if (!work.stopped.get() && downloads.store.owns(id, runToken)) {
                                val latest = downloads.store.row(id)
                                val madeProgress = latest != null &&
                                    (latest.checkpoint.bytes + latest.audioCheckpoint.bytes) >
                                    (latestRow.checkpoint.bytes + latestRow.audioCheckpoint.bytes)
                                val failures = if (madeProgress) {
                                    1
                                } else {
                                    (latest?.failures ?: 0) + 1
                                }
                                retry = failures <= 6
                                downloads.store.update(
                                    id,
                                    ContentValues().apply {
                                        put("failures", failures)
                                        put("status", if (retry) "retrying" else "failed")
                                        put(
                                            "error",
                                            if (retry) {
                                                "Connection interrupted. Waiting to retry."
                                            } else {
                                                "Repeated connection failures. Tap Retry to continue."
                                            }
                                        )
                                        put(
                                            "nextRetry",
                                            System.currentTimeMillis() + maxOf(
                                                error.retryAfterMs,
                                                minOf(300_000L, 10_000L * (1L shl minOf(failures - 1, 5)))
                                            )
                                        )
                                    }
                                )
                                downloads.notifyChanged()
                                notify(
                                    params = params,
                                    row = latestRow,
                                    text = if (retry) "Waiting to retry…" else "Download failed. Tap Retry.",
                                    ongoing = retry,
                                    work = work,
                                    indeterminate = retry,
                                    isAlert = !retry,
                                    actionMode = if (retry) NotificationActionMode.ACTIVE else NotificationActionMode.ERROR
                                )
                            }
                        }
                    } catch (_: Exception) {
                        downloads.withItemLock(latestRow.name) {
                            if (!work.stopped.get() && downloads.store.owns(id, runToken)) {
                                downloads.store.state(id, "failed", "Storage or media validation failed. Tap Retry.")
                                downloads.notifyChanged()
                                notify(
                                    params = params,
                                    row = latestRow,
                                    text = "Download needs attention. Tap Retry.",
                                    ongoing = false,
                                    work = work,
                                    isAlert = true,
                                    actionMode = NotificationActionMode.ERROR
                                )
                            }
                        }
                    }
                    if (!retry) break
                }
            } catch (_: InterruptedException) {
                retry = false
            } finally {
                downloads.metrics.clear(id)
                downloads.releaseTransferSlot(id)
                work.thread = null
                downloads.running.remove(id, work)
                work.done.countDown()
                Thread.interrupted()
                if (!work.osStopped) {
                    main.post {
                        Log.i("HampVidDownload", "job=$id wantsReschedule=$retry")
                        jobFinished(params, false)
                        controlExecutor.execute {
                            downloads.dismissStoppedNotification(id)
                            if (retry) {
                                downloads.requeue(id, ownedRun)
                            } else {
                                downloads.notifyChanged()
                            }
                        }
                    }
                } else {
                    controlExecutor.execute {
                        downloads.dismissStoppedNotification(id)
                        downloads.notifyChanged()
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.jobId - 710000
        val row = downloads.store.row(id) ?: return false
        return downloads.withItemLock(row.name) {
            val current = downloads.store.row(id) ?: return@withItemLock false
            val work = downloads.running[id]
            val userStopped = Build.VERSION.SDK_INT >= 31 && params.stopReason == JobParameters.STOP_REASON_USER
            val resume = !userStopped && current.status !in listOf(
                "paused", "cancelled", "completed", "failed", "needs-source"
            )
            if (userStopped && current.status !in listOf("completed", "cancelled")) {
                downloads.store.state(id, "paused", "Stopped by Android. Tap Resume to continue.")
            }
            if (resume) {
                val status = if (Build.VERSION.SDK_INT >= 31 && params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY) {
                    "waiting-network"
                } else {
                    "queued"
                }
                downloads.store.state(id, status, "Android will continue when constraints allow.")
            }
            downloads.notifyChanged()
            work?.osStopped = true
            work?.stop()
            if (resume && work != null) {
                controlExecutor.execute {
                    if (work.done.await(30, TimeUnit.SECONDS)) {
                        downloads.requeue(id, current.run)
                    }
                }
            }
            resume
        }
    }

    private enum class NotificationActionMode { ACTIVE, ERROR, NONE }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false
    }

    private fun ensureNotificationChannels() {
        if (channelsCreated) return
        synchronized(channelLock) {
            if (channelsCreated) return
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Ongoing video and audio downloads"
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Download alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Completed or failed downloads"
                }
            )
            channelsCreated = true
        }
    }

    private fun controlPendingIntent(rowId: Int, action: String, requestOffset: Int): PendingIntent {
        val intent = Intent(this, DownloadControlReceiver::class.java).apply {
            this.action = action
            putExtra("id", rowId)
        }
        return PendingIntent.getBroadcast(
            this,
            rowId * 10 + requestOffset,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(
        row: DownloadRow,
        text: String,
        ongoing: Boolean,
        progressPercent: Int? = null,
        indeterminate: Boolean = false,
        isAlert: Boolean = false,
        actionMode: NotificationActionMode = if (ongoing) NotificationActionMode.ACTIVE else NotificationActionMode.NONE
    ): Notification? {
        ensureNotificationChannels()
        val open = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_LIBRARY_TAB, "offline")
        }
        val intent = PendingIntent.getActivity(
            this,
            row.id,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val channelId = if (isAlert && !ongoing) CHANNEL_ALERTS else CHANNEL_PROGRESS
        val smallIcon = when {
            ongoing -> android.R.drawable.stat_sys_download
            actionMode == NotificationActionMode.ERROR -> android.R.drawable.stat_notify_error
            else -> android.R.drawable.stat_sys_download_done
        }
        val catalogue = row.data.optJSONObject("catalogue")
        val title = catalogue?.optString("displayTitle")?.takeIf { it.isNotBlank() }?.take(120)
            ?: catalogue?.optString("title")?.takeIf { it.isNotBlank() }?.take(120)
            ?: "HampVid download"

        return Notification.Builder(this, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(intent)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(ongoing)
            .setAutoCancel(!ongoing)
            .apply {
                if (ongoing) {
                    if (progressPercent != null) {
                        setProgress(100, progressPercent.coerceIn(0, 100), false)
                    } else if (indeterminate) {
                        setProgress(0, 0, true)
                    }
                }
                when (actionMode) {
                    NotificationActionMode.ACTIVE -> {
                        addAction(Notification.Action.Builder(null, "Pause", controlPendingIntent(row.id, ACTION_PAUSE, 1)).build())
                        addAction(Notification.Action.Builder(null, "Cancel", controlPendingIntent(row.id, ACTION_CANCEL, 2)).build())
                    }
                    NotificationActionMode.ERROR -> {
                        addAction(Notification.Action.Builder(null, "Retry", controlPendingIntent(row.id, ACTION_RETRY, 3)).build())
                        addAction(Notification.Action.Builder(null, "Cancel", controlPendingIntent(row.id, ACTION_CANCEL, 2)).build())
                    }
                    NotificationActionMode.NONE -> Unit
                }
            }
            .build()
    }

    private fun dispatchNotification(
        params: JobParameters,
        notificationId: Int,
        notification: Notification,
        ongoing: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= 34) {
            val endPolicy = if (ongoing) JOB_END_NOTIFICATION_POLICY_REMOVE else JOB_END_NOTIFICATION_POLICY_DETACH
            try {
                setNotification(params, notificationId, notification, endPolicy)
                return
            } catch (_: Exception) {
                Log.w("HampVidDownload", "setNotification failed; falling back to NotificationManager")
            }
        }
        if (!canPostNotifications()) return
        try {
            getSystemService(NotificationManager::class.java)?.notify(notificationId, notification)
        } catch (_: Exception) {
            Log.w("HampVidDownload", "NotificationManager.notify failed")
        }
    }

    private fun postNotificationImmediate(
        params: JobParameters,
        row: DownloadRow,
        text: String,
        ongoing: Boolean,
        work: RunningTransfer
    ) {
        if (work.stopped.get() || work.osStopped || downloads.running[row.id] !== work) return
        val notification = buildNotification(
            row = row,
            text = text,
            ongoing = ongoing,
            indeterminate = ongoing,
            actionMode = if (ongoing) NotificationActionMode.ACTIVE else NotificationActionMode.NONE
        ) ?: return
        dispatchNotification(params, 900000 + row.id, notification, ongoing)
    }

    private fun notify(
        params: JobParameters,
        row: DownloadRow,
        text: String,
        ongoing: Boolean,
        work: RunningTransfer,
        progressPercent: Int? = null,
        indeterminate: Boolean = false,
        isAlert: Boolean = false,
        actionMode: NotificationActionMode = if (ongoing) NotificationActionMode.ACTIVE else NotificationActionMode.NONE
    ) {
        // Verify latest DB ownership on the calling background worker thread (never on the main thread).
        val latest = downloads.withItemLock(row.name) {
            downloads.store.row(row.id)
        } ?: return
        if (ongoing && latest.status !in NativeDownloads.ACTIVE_STATUSES) return
        val notification = buildNotification(
            row = latest,
            text = text,
            ongoing = ongoing,
            progressPercent = progressPercent,
            indeterminate = indeterminate,
            isAlert = isAlert,
            actionMode = actionMode
        ) ?: return

        main.post {
            if (work.stopped.get() || work.osStopped || downloads.isCancelled(row.id)) return@post
            if (ongoing && downloads.running[row.id] !== work) return@post
            dispatchNotification(params, 900000 + row.id, notification, ongoing)
        }
    }

    companion object {
        const val CHANNEL_PROGRESS = "hampvid-downloads"
        const val CHANNEL_ALERTS = "hampvid-downloads-alerts"
        const val ACTION_PAUSE = "com.hamp.vid.DOWNLOAD_PAUSE"
        const val ACTION_CANCEL = "com.hamp.vid.DOWNLOAD_CANCEL"
        const val ACTION_RETRY = "com.hamp.vid.DOWNLOAD_RETRY"
        const val EXTRA_OPEN_LIBRARY_TAB = "com.hamp.vid.OPEN_LIBRARY_TAB"
        private const val PROGRESS_NOTIFY_INTERVAL_MS = 850L

        private val WEB_CLIENT_TAGS = setOf("WEB", "MWEB", "WEB_EMBEDDED_PLAYER", "WEB_REMIX", "TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
        private val executor = Executors.newFixedThreadPool(4)
        internal val controlExecutor = Executors.newSingleThreadExecutor()
        private val channelLock = Any()

        @Volatile
        private var channelsCreated = false

        internal fun jsonObjectToStringMap(obj: org.json.JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            return buildMap {
                obj.keys().forEach { key ->
                    val value = obj.optString(key)
                    if (value.isNotBlank()) put(key, value)
                }
            }
        }

        internal fun extractClientTag(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val parsed = url.toHttpUrlOrNull() ?: return null
            return parsed.queryParameter("c")?.trim()?.uppercase(Locale.ROOT)?.takeIf {
                it.matches(Regex("[A-Z0-9_]{2,40}"))
            }
        }

        internal fun buildRequestHeaders(url: String, storedHeaders: Map<String, String>): Map<String, String> {
            val result = linkedMapOf<String, String>()
            storedHeaders.forEach { (key, value) ->
                if (key.isNotBlank() && value.isNotBlank()) result[key] = value
            }
            val clientTag = extractClientTag(url)
            val isWebLike = clientTag != null && clientTag in WEB_CLIENT_TAGS
            val hasReferer = result.keys.any { it.equals("referer", ignoreCase = true) }
            val hasOrigin = result.keys.any { it.equals("origin", ignoreCase = true) }
            // Only supply default YouTube Web Origin/Referer for web-like clients.
            // Sending them on ANDROID_VR / IOS / ANDROID signed URLs causes CDN HTTP 403 rejections.
            if (isWebLike) {
                val origin = if (clientTag == "MWEB") "https://m.youtube.com" else "https://www.youtube.com"
                if (!hasOrigin) result["Origin"] = origin
                if (!hasReferer) result["Referer"] = "$origin/"
            }
            return result
        }

        internal fun computeProgressPercent(doneBytes: Long, totalBytes: Long): Int? {
            if (totalBytes <= 0L) return null
            return ((doneBytes.coerceAtLeast(0L) * 100L) / totalBytes).toInt().coerceIn(0, 100)
        }
    }
}

class DownloadControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (id < 0) return
        val action = intent.action ?: NativeDownloadService.ACTION_PAUSE
        val pending = goAsync()
        NativeDownloadService.controlExecutor.execute {
            try {
                val downloads = NativeDownloads.get(context)
                when (action) {
                    NativeDownloadService.ACTION_CANCEL -> downloads.removeById(id)
                    NativeDownloadService.ACTION_RETRY -> {
                        val next = runCatching { downloads.resume(id) }.getOrNull()
                        if (next != null) {
                            (context.applicationContext as? com.hamp.vid.HampVidApplication)
                                ?.downloadRepository
                                ?.handleNotificationRetry(id)
                        }
                    }
                    else -> downloads.requestPause(id)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

