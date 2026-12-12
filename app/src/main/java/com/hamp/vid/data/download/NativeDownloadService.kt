package com.hamp.vid.data.download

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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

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
                        notify(params, latestRow, "Waiting to retry", ongoing = true, work = work)
                        if (delay > 0) Thread.sleep(delay)
                        if (work.stopped.get()) {
                            retry = false
                            break
                        }
                    }
                    retry = false
                    var runToken: String? = null
                    try {
                        if (downloads.recoverPublication(id) { !work.stopped.get() }) {
                            when (downloads.store.row(id)?.status) {
                                "completed" -> notify(params, latestRow, "Ready offline", ongoing = false, work = work)
                                "failed" -> notify(params, latestRow, "Recovered media needs retry in HampVid", ongoing = false, work = work)
                            }
                            return@execute
                        }
                        val current = downloads.lock(latestRow.name).withLockValue {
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
                        val headers = mutableMapOf(
                            "Referer" to "https://www.youtube.com/",
                            "Origin" to "https://www.youtube.com"
                        )
                        data.optJSONObject("headers")?.let { values ->
                            values.keys().forEach { key -> headers[key] = values.getString(key) }
                        }
                        val source = TransferSource(
                            url = data.getString("uri"),
                            headers = headers,
                            expectedBytes = data.optLong("expectedBytes", -1),
                            mime = data.optString("expectedMimeType").takeIf { it.isNotBlank() && it != "null" }
                        )
                        var latestVideoState = saved
                        var latestAudioState = current.audioCheckpoint
                        fun combinedProgressText(): String {
                            return if (processing == "mux-av") {
                                val done = latestVideoState.bytes + latestAudioState.bytes
                                val total = if (latestVideoState.total > 0 && latestAudioState.total > 0) {
                                    latestVideoState.total + latestAudioState.total
                                } else {
                                    -1L
                                }
                                if (total > 0) "${done * 100 / total}% downloaded" else "$done bytes downloaded"
                            } else {
                                if (latestVideoState.total > 0) {
                                    "${latestVideoState.bytes * 100 / latestVideoState.total}% downloaded"
                                } else {
                                    "${latestVideoState.bytes} bytes downloaded"
                                }
                            }
                        }

                        latestVideoState = work.engine.transfer(
                            source = source,
                            file = downloads.store.part(current),
                            saved = saved,
                            active = { !work.stopped.get() && !Thread.currentThread().isInterrupted },
                            checkpoint = { state ->
                                latestVideoState = state
                                downloads.store.checkpoint(id, current.run, state)
                                downloads.notifyChanged()
                                notify(params, current, combinedProgressText(), ongoing = true, work = work)
                            }
                        )
                        if (work.stopped.get()) throw TransferStopped()

                        if (processing == "mux-av") {
                            val audioPartFile = downloads.store.audioPart(current)
                            val savedAudio = current.audioCheckpoint
                            val alreadyAudioTransferred = savedAudio.total > 0 && savedAudio.bytes == savedAudio.total &&
                                audioPartFile.length() == savedAudio.total
                            val audioExpiry = data.optDouble("audioExpiresAt", Double.POSITIVE_INFINITY)
                            if (!alreadyAudioTransferred && audioExpiry.isFinite() && audioExpiry <= System.currentTimeMillis() + 5000) {
                                throw SourceRequired(403)
                            }
                            val audioHeaders = mutableMapOf(
                                "Referer" to "https://www.youtube.com/",
                                "Origin" to "https://www.youtube.com"
                            )
                            data.optJSONObject("audioHeaders")?.let { values ->
                                values.keys().forEach { key -> audioHeaders[key] = values.getString(key) }
                            }
                            val audioSource = TransferSource(
                                url = data.getString("audioUri"),
                                headers = audioHeaders,
                                expectedBytes = data.optLong("audioExpectedBytes", -1),
                                mime = data.optString("audioExpectedMimeType").takeIf { it.isNotBlank() && it != "null" }
                            )
                            latestAudioState = work.engine.transfer(
                                source = audioSource,
                                file = audioPartFile,
                                saved = savedAudio,
                                active = { !work.stopped.get() && !Thread.currentThread().isInterrupted },
                                checkpoint = { audioState ->
                                    latestAudioState = audioState
                                    downloads.store.audioCheckpoint(id, current.run, audioState)
                                    downloads.notifyChanged()
                                    notify(params, current, combinedProgressText(), ongoing = true, work = work)
                                }
                            )
                            if (work.stopped.get()) throw TransferStopped()
                        }

                        var publish = downloads.store.part(current)
                        if (processing == "extract-audio" || processing == "mux-av") {
                            downloads.lock(latestRow.name).withLockValue {
                                if (work.stopped.get() || !downloads.store.owns(id, current.run)) {
                                    throw TransferStopped()
                                }
                                downloads.store.state(id, "processing")
                            }
                            downloads.notifyChanged()
                            val statusText = if (processing == "mux-av") "Muxing video and audio" else "Processing audio"
                            notify(params, current, statusText, ongoing = true, work = work)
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
                        MediaValidation.check(
                            publish,
                            data.optJSONObject("catalogue")?.optString("format") == "audio",
                            data.optJSONObject("catalogue")?.optString("mimeType")
                        )
                        FileOutputStream(publish, true).use { it.fd.sync() }
                        downloads.lock(latestRow.name).withLockValue {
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
                        downloads.notifyChanged()
                        downloads.store.part(current).delete()
                        downloads.store.audioPart(current).delete()
                        downloads.store.processed(current).delete()
                        notify(params, current, "Ready offline", ongoing = false, work = work)
                    } catch (_: TransferStopped) {
                        // Control operations own state.
                    } catch (error: SourceRequired) {
                        downloads.lock(latestRow.name).withLockValue {
                            if (!work.stopped.get() && downloads.store.owns(id, runToken)) {
                                downloads.store.state(
                                    id,
                                    "needs-source",
                                    "Media link refused or expired (HTTP ${error.status}). Tap Retry to refresh."
                                )
                                downloads.notifyChanged()
                                notify(params, latestRow, "Open HampVid to refresh the media link", ongoing = false, work = work)
                            }
                        }
                    } catch (error: NetworkFailure) {
                        downloads.lock(latestRow.name).withLockValue {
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
                                notify(params, latestRow, if (retry) "Waiting to retry" else "Tap Retry in HampVid", ongoing = retry, work = work)
                            }
                        }
                    } catch (_: Exception) {
                        downloads.lock(latestRow.name).withLockValue {
                            if (!work.stopped.get() && downloads.store.owns(id, runToken)) {
                                downloads.store.state(id, "failed", "Storage or media validation failed. Tap Retry.")
                                downloads.notifyChanged()
                                notify(params, latestRow, "Download needs attention in HampVid", ongoing = false, work = work)
                            }
                        }
                    }
                    if (!retry) break
                }
            } catch (_: InterruptedException) {
                retry = false
            } finally {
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
        return downloads.lock(row.name).withLockValue {
            val current = downloads.store.row(id) ?: return@withLockValue false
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

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26 || channelCreated) return
        synchronized(channelLock) {
            if (channelCreated) return
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel("hampvid-downloads", "Downloads", NotificationManager.IMPORTANCE_LOW)
            )
            channelCreated = true
        }
    }

    private fun buildNotification(row: DownloadRow, text: String, ongoing: Boolean): Notification? {
        ensureNotificationChannel()
        val open = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        val intent = PendingIntent.getActivity(
            this,
            row.id,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getBroadcast(
            this,
            row.id,
            Intent(this, DownloadControlReceiver::class.java).putExtra("id", row.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "hampvid-downloads")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(row.data.optJSONObject("catalogue")?.optString("title")?.take(120) ?: "HampVid download")
            .setContentText(text)
            .setContentIntent(intent)
            .setOngoing(ongoing)
            .apply {
                if (ongoing) addAction(Notification.Action.Builder(null, "Pause", pause).build())
            }
            .build()
    }

    private fun postNotificationImmediate(
        params: JobParameters,
        row: DownloadRow,
        text: String,
        ongoing: Boolean,
        work: RunningTransfer
    ) {
        if (Build.VERSION.SDK_INT < 34) return
        if (work.stopped.get() || work.osStopped || downloads.running[row.id] !== work) return
        val notification = buildNotification(row, text, ongoing) ?: return
        val endPolicy = if (ongoing) JOB_END_NOTIFICATION_POLICY_REMOVE else JOB_END_NOTIFICATION_POLICY_DETACH
        try {
            setNotification(params, 900000 + row.id, notification, endPolicy)
        } catch (_: Exception) {
            Log.w("HampVidDownload", "Initial download notification could not be registered")
        }
    }

    private fun notify(
        params: JobParameters,
        row: DownloadRow,
        text: String,
        ongoing: Boolean,
        work: RunningTransfer
    ) {
        if (Build.VERSION.SDK_INT < 34) return
        // Verify latest DB ownership on the calling background worker thread (never on the main thread).
        val latest = downloads.lock(row.name).withLockValue {
            downloads.store.row(row.id)
        } ?: return
        if (ongoing && latest.status !in NativeDownloads.ACTIVE_STATUSES) return
        val notification = buildNotification(latest, text, ongoing) ?: return
        val endPolicy = if (ongoing) JOB_END_NOTIFICATION_POLICY_REMOVE else JOB_END_NOTIFICATION_POLICY_DETACH

        main.post {
            if (work.stopped.get() || work.osStopped) return@post
            if (ongoing && downloads.running[row.id] !== work) return@post
            try {
                setNotification(params, 900000 + row.id, notification, endPolicy)
            } catch (_: Exception) {
                Log.w("HampVidDownload", "Download notification could not be registered")
            }
        }
    }

    companion object {
        private val executor = Executors.newFixedThreadPool(3)
        internal val controlExecutor = Executors.newSingleThreadExecutor()
        private val channelLock = Any()

        @Volatile
        private var channelCreated = false
    }
}

class DownloadControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (id < 0) return
        val pending = goAsync()
        NativeDownloadService.controlExecutor.execute {
            try {
                NativeDownloads.get(context).requestPause(id)
            } finally {
                pending.finish()
            }
        }
    }
}

private inline fun <T> ReentrantLock.withLockValue(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
