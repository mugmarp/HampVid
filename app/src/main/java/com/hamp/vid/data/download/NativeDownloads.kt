package com.hamp.vid.data.download

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import com.hamp.vid.HampVidApplication
import com.hamp.vid.data.network.AndroidNetworkPolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class RunningTransfer {
    val stopped = AtomicBoolean(false)
    val done = CountDownLatch(1)
    val engine = TransferEngine(TransferEngine.sharedClient)

    @Volatile
    var thread: Thread? = null

    @Volatile
    var osStopped = false

    fun stop() {
        stopped.set(true)
        engine.cancel()
        thread?.interrupt()
    }
}

class NativeDownloads private constructor(private val context: Context) {
    internal val store = DownloadStore(context)
    internal val running = ConcurrentHashMap<Int, RunningTransfer>()
    internal val metrics = DownloadTransferMetrics()
    private val operations = ReentrantLock()

    @Volatile
    private var clearing = false
    private class RefCountedLock {
        val mutex = ReentrantLock()
        var waiters = 0
    }

    private val missingSince = ConcurrentHashMap<Int, Long>()
    private val lockTable = HashMap<String, RefCountedLock>()
    private val recovering = ConcurrentHashMap.newKeySet<Int>()
    private val cancelledJobIds = ConcurrentHashMap.newKeySet<Int>()
    private val activeTransferSlots = ConcurrentHashMap.newKeySet<Int>()
    private val publicationExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val policyExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun preferences() = (context.applicationContext as? HampVidApplication)?.playbackPreferences

    internal fun allowMobileData(): Boolean = preferences()?.allowMobileDataDownloads?.value ?: true
    internal fun maxWifiDownloads(): Int = preferences()?.maxWifiDownloads?.value ?: 2
    internal fun maxCellularDownloads(): Int = preferences()?.maxCellularDownloads?.value ?: 1

    internal val sharedRateLimiter = TokenBucketRateLimiter(
        bytesPerSecondProvider = {
            val kbps = preferences()?.downloadSpeedLimitKbps?.value ?: 0
            if (kbps <= 0) 0L else kbps.toLong() * 1024L
        }
    )

    internal fun tryAcquireTransferSlot(jobId: Int, isMetered: Boolean): DownloadGateDecision {
        if (isMetered && !allowMobileData()) return DownloadGateDecision.WAIT_UNMETERED
        synchronized(activeTransferSlots) {
            if (activeTransferSlots.contains(jobId)) return DownloadGateDecision.ALLOW
            val decision = DownloadConcurrencyPolicy.canStartDownload(
                isMetered = isMetered,
                allowMobileData = allowMobileData(),
                activeCount = activeTransferSlots.size,
                maxWifi = maxWifiDownloads(),
                maxCellular = maxCellularDownloads()
            )
            if (decision == DownloadGateDecision.ALLOW) {
                activeTransferSlots.add(jobId)
            }
            return decision
        }
    }

    internal fun releaseTransferSlot(jobId: Int) {
        val removed = synchronized(activeTransferSlots) {
            activeTransferSlots.remove(jobId)
        }
        if (removed) {
            policyExecutor.execute { wakeNextQueuedJob() }
        }
    }

    private fun wakeNextQueuedJob() {
        if (clearing) return
        val allowMobile = allowMobileData()
        val profile = runCatching { AndroidNetworkPolicy.currentProfile(context) }.getOrNull()
        if (profile?.isOffline == true) return
        val isMetered = profile?.isMetered ?: false
        if (isMetered && !allowMobile) return
        val activeCount = synchronized(activeTransferSlots) { activeTransferSlots.size }
        val limit = (if (isMetered) maxCellularDownloads() else maxWifiDownloads()).coerceIn(1, 4)
        if (activeCount >= limit) return
        val next = store.rows()
            .asReversed()
            .firstOrNull { it.status == "queued" && running[it.id] == null } ?: return
        withItemLock(next.name) {
            val current = store.row(next.id) ?: return@withItemLock
            if (current.status != "queued" || running[current.id] != null) return@withItemLock
            store.update(
                current.id,
                ContentValues().apply { put("nextRetry", 0L) }
            )
            schedule(requireNotNull(store.row(current.id)), userInitiated = false)
            notifyChanged()
        }
    }

    private val _updates = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    internal fun notifyChanged() {
        _updates.tryEmit(Unit)
    }

    internal fun isCancelled(id: Int): Boolean = cancelledJobIds.contains(id)

    internal fun <T> withItemLock(name: String, block: () -> T): T {
        val entry = synchronized(lockTable) {
            lockTable.getOrPut(name) { RefCountedLock() }.also { it.waiters++ }
        }
        entry.mutex.lock()
        try {
            return block()
        } finally {
            entry.mutex.unlock()
            synchronized(lockTable) {
                entry.waiters--
                if (entry.waiters == 0 && lockTable[name] === entry) {
                    lockTable.remove(name)
                }
            }
        }
    }

    private fun scheduler(): JobScheduler {
        val base = context.getSystemService(JobScheduler::class.java)
        return if (Build.VERSION.SDK_INT >= 34) base.forNamespace("hampvid-downloads") else base
    }

    private fun schedulerId(id: Int) = id + 710000

    private fun validate(data: JSONObject) {
        require(data.toString().length <= 131072) { "Download metadata is too large." }
        require(data.getString("videoId").matches(Regex("[A-Za-z0-9_-]{6,20}"))) { "Invalid video ID." }
        val name = data.getString("fileName")
        require(name.matches(Regex("[A-Za-z0-9_.-]{1,180}")) && name != "." && name != "..") {
            "Invalid download filename."
        }
        require(data.getString("uri").toHttpUrlOrNull()?.isHttps == true) {
            "A secure media URL is required."
        }
        val size = data.optDouble("expectedBytes", -1.0)
        require(size == -1.0 || (size > 0 && size <= 9007199254740991.0 && size % 1 == 0.0)) {
            "Invalid expected size."
        }
        val processing = if (data.isNull("processing")) "" else data.optString("processing")
        require(processing in listOf("", "extract-audio", "mux-av")) { "Unsupported media processing." }
        require(processing != "extract-audio" || name.endsWith(".m4a")) {
            "AAC extraction requires M4A."
        }
        if (processing == "mux-av") {
            require(name.endsWith(".mp4")) { "Adaptive video/audio muxing requires MP4." }
            require(data.optString("audioUri").toHttpUrlOrNull()?.isHttps == true) {
                "A secure audio stream URL is required for MP4 muxing."
            }
            val audioSize = data.optDouble("audioExpectedBytes", -1.0)
            require(audioSize == -1.0 || (audioSize > 0 && audioSize <= 9007199254740991.0 && audioSize % 1 == 0.0)) {
                "Invalid expected audio size."
            }
        }
    }

    private fun buildJobInfo(row: DownloadRow, userInitiated: Boolean): JobInfo {
        val builder = JobInfo.Builder(
            schedulerId(row.id),
            ComponentName(context, NativeDownloadService::class.java)
        )
            .setRequiredNetworkType(DownloadConcurrencyPolicy.requiredJobNetworkType(allowMobileData()))
            .setPersisted(true)
            .setBackoffCriteria(10000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setRequiresStorageNotLow(true)

        if (!userInitiated) {
            val delay = (row.nextRetry - System.currentTimeMillis()).coerceAtLeast(0)
            if (delay > 0) builder.setMinimumLatency(delay)
            if (Build.VERSION.SDK_INT >= 33) builder.setPriority(JobInfo.PRIORITY_HIGH)
        } else if (Build.VERSION.SDK_INT >= 34) {
            builder.setUserInitiated(true)
        }

        if (Build.VERSION.SDK_INT >= 28) {
            val videoEst = row.data.optLong("expectedBytes", -1L).coerceAtLeast(0L)
            val audioEst = row.data.optLong("audioExpectedBytes", -1L).coerceAtLeast(0L)
            val totalEst = videoEst + audioEst
            if (totalEst > 0L) {
                builder.setEstimatedNetworkBytes(totalEst, 0L)
            }
        }
        return builder.build()
    }

    private fun schedule(row: DownloadRow, userInitiated: Boolean = true): Boolean {
        val jobScheduler = scheduler()
        var result = try {
            jobScheduler.schedule(buildJobInfo(row, userInitiated))
        } catch (_: Exception) {
            JobScheduler.RESULT_FAILURE
        }
        if (result != JobScheduler.RESULT_SUCCESS && userInitiated && Build.VERSION.SDK_INT >= 34) {
            // If the app is no longer in an eligible foreground state for UIJ, fall back to a
            // standard constrained background job rather than failing the user's transfer immediately.
            result = try {
                jobScheduler.schedule(buildJobInfo(row, userInitiated = false))
            } catch (_: Exception) {
                JobScheduler.RESULT_FAILURE
            }
        }
        if (result != JobScheduler.RESULT_SUCCESS) {
            store.state(row.id, "paused", "Android could not start this transfer. Tap Resume.")
            notifyChanged()
        }
        return result == JobScheduler.RESULT_SUCCESS
    }

    internal fun requeue(id: Int, expectedRun: String?): Boolean {
        val row = store.row(id) ?: return false
        return withItemLock(row.name) {
            val current = store.row(id) ?: return@withItemLock false
            if (clearing || running[id] != null || current.run != expectedRun ||
                current.status !in listOf("queued", "waiting-network", "retrying")
            ) {
                return@withItemLock false
            }
            schedule(current, userInitiated = false).also {
                notifyChanged()
            }
        }
    }

    fun enqueue(data: JSONObject, epoch: Long): OfflineDownloadItem {
        validate(data)
        val name = data.getString("fileName")
        return operations.withLock {
            check(!clearing && store.epoch() == epoch) {
                "Local download data changed. Retry the download."
            }
            withItemLock(name) {
                val old = store.byName(name)
                if (old != null) {
                    check(old.status in listOf("completed", "failed", "cancelled")) {
                        "This file already has a persistent download."
                    }
                    check(running[old.id] == null) { "The previous transfer is still stopping." }
                    check(old.status != "completed" || !store.output(old).isFile) {
                        "This format is already saved."
                    }
                    cleanup(old)
                    store.remove(old.id)
                }
                val row = store.insert(name, data)
                schedule(row, userInitiated = true)
                val latest = requireNotNull(store.row(row.id))
                notifyChanged()
                store.snapshot(latest)
            }
        }
    }

    fun epoch(): Long = store.epoch()

    fun clearAll() {
        var acquired = false
        try {
            val rows = operations.withLock {
                check(!clearing) { "Downloads are already being cleared." }
                clearing = true
                acquired = true
                store.advanceEpoch()
                store.rows().also { items ->
                    items.forEach { row ->
                        withItemLock(row.name) {
                            cancelledJobIds.add(row.id)
                            store.state(row.id, "cancelled")
                            running[row.id]?.stop()
                            scheduler().cancel(schedulerId(row.id))
                        }
                    }
                }
            }
            notifyChanged()
            rows.forEach { row ->
                awaitStopped(row.id)
                withItemLock(row.name) {
                    cleanup(row)
                    store.remove(row.id)
                }
                cancelledJobIds.remove(row.id)
                missingSince.remove(row.id)
                metrics.clear(row.id)
                dismissStoppedNotification(row.id)
            }
            metrics.clearAll()
            notifyChanged()
        } finally {
            if (acquired) operations.withLock { clearing = false }
        }
    }

    private fun cleanup(row: DownloadRow) {
        for (file in listOf(store.part(row), store.audioPart(row), store.processed(row), store.output(row))) {
            check(!file.exists() || file.delete()) { "A download file could not be removed." }
        }
    }

    internal fun requestPause(id: Int) {
        val row = store.row(id) ?: return
        withItemLock(row.name) {
            if (store.row(id)?.status !in listOf("completed", "cancelled")) {
                store.state(id, "paused")
            }
            running[id]?.stop()
            scheduler().cancel(schedulerId(id))
            metrics.clear(id)
        }
        dismissStoppedNotification(id)
        notifyChanged()
    }

    fun pause(id: Int) {
        requestPause(id)
        awaitStopped(id)
        metrics.clear(id)
        dismissStoppedNotification(id)
        notifyChanged()
    }

    fun pauseAll(): Int {
        val targets = store.rows().filter { it.status in PAUSABLE_STATUSES }
        val pausedRows = mutableListOf<DownloadRow>()
        targets.forEach { row ->
            withItemLock(row.name) {
                val current = store.row(row.id) ?: return@withItemLock
                if (current.status in PAUSABLE_STATUSES) {
                    store.state(row.id, "paused")
                    running[row.id]?.stop()
                    scheduler().cancel(schedulerId(row.id))
                    metrics.clear(row.id)
                    pausedRows.add(current)
                }
            }
        }
        if (pausedRows.isNotEmpty()) {
            pausedRows.forEach { row ->
                runCatching { awaitStopped(row.id) }
                dismissStoppedNotification(row.id)
            }
            notifyChanged()
        }
        return pausedRows.size
    }

    fun clearQueue(): Int {
        var acquired = false
        try {
            val cancelledRows = operations.withLock {
                check(!clearing) { "Downloads are already being cleared." }
                clearing = true
                acquired = true
                val targets = store.rows().filter { it.status != "completed" && it.status != "publishing" }
                val collected = mutableListOf<DownloadRow>()
                targets.forEach { row ->
                    withItemLock(row.name) {
                        val current = store.row(row.id) ?: return@withItemLock
                        if (current.status != "completed" && current.status != "publishing") {
                            cancelledJobIds.add(current.id)
                            store.state(current.id, "cancelled")
                            running[current.id]?.stop()
                            scheduler().cancel(schedulerId(current.id))
                            metrics.clear(current.id)
                            collected.add(current)
                        }
                    }
                }
                collected
            }
            if (cancelledRows.isNotEmpty()) {
                notifyChanged()
                cancelledRows.forEach { row ->
                    runCatching { awaitStopped(row.id) }
                    withItemLock(row.name) {
                        val latest = store.row(row.id)
                        if (latest == null || latest.status == "cancelled") {
                            runCatching { cleanup(row) }
                            store.remove(row.id)
                        }
                    }
                    cancelledJobIds.remove(row.id)
                    missingSince.remove(row.id)
                    metrics.clear(row.id)
                    dismissStoppedNotification(row.id)
                }
                notifyChanged()
            }
            return cancelledRows.size
        } finally {
            if (acquired) operations.withLock { clearing = false }
        }
    }

    fun renameDisplayTitle(id: Int, newTitle: String): Boolean {
        val cleaned = newTitle.trim().take(180)
        if (cleaned.isEmpty()) return false
        val row = store.row(id) ?: return false
        return withItemLock(row.name) {
            val current = store.row(id) ?: return@withItemLock false
            val data = JSONObject(current.data.toString())
            val catalogue = data.optJSONObject("catalogue") ?: JSONObject()
            val originalTitle = catalogue.optString("title")
            if (cleaned == originalTitle) {
                catalogue.remove("displayTitle")
            } else {
                catalogue.put("displayTitle", cleaned)
            }
            data.put("catalogue", catalogue)
            store.update(id, ContentValues().apply { put("data", data.toString()) })
            notifyChanged()
            true
        }
    }

    fun updateHasCaptions(videoId: String, hasCaptions: Boolean): Int {
        val targets = store.rows().filter { it.data.optString("videoId") == videoId }
        var updated = 0
        targets.forEach { row ->
            withItemLock(row.name) {
                val current = store.row(row.id) ?: return@withItemLock
                val data = JSONObject(current.data.toString())
                val catalogue = data.optJSONObject("catalogue") ?: JSONObject()
                if (catalogue.optBoolean("hasCaptions", false) != hasCaptions) {
                    catalogue.put("hasCaptions", hasCaptions)
                    data.put("catalogue", catalogue)
                    store.update(current.id, ContentValues().apply { put("data", data.toString()) })
                    updated++
                }
            }
        }
        if (updated > 0) notifyChanged()
        return updated
    }

    internal fun dismissStoppedNotification(id: Int) {
        fun dismiss() {
            try {
                context.getSystemService(NotificationManager::class.java)?.cancel(900000 + id)
            } catch (_: Exception) {
            }
        }
        val row = store.row(id)
        if (row == null) {
            if (running[id] == null) dismiss()
            return
        }
        withItemLock(row.name) {
            val latest = store.row(id)
            if (running[id] == null && (latest == null || latest.status in listOf("paused", "cancelled", "queued", "waiting-network"))) {
                dismiss()
            }
        }
    }

    private fun awaitStopped(id: Int) {
        check(running[id]?.done?.await(30, TimeUnit.SECONDS) != false) {
            "Download is still stopping. Retry shortly."
        }
    }

    fun applyNetworkPolicyChange() {
        val allowMobile = allowMobileData()
        val profile = runCatching { AndroidNetworkPolicy.currentProfile(context) }.getOrNull()
        val meteredNow = profile?.isMetered ?: false
        val offlineNow = profile?.isOffline ?: false
        store.rows().forEach { row ->
            withItemLock(row.name) {
                val current = store.row(row.id) ?: return@withItemLock
                if (current.status !in ACTIVE_STATUSES) return@withItemLock
                val activeTransfer = running[row.id]
                if (!allowMobile && !offlineNow && meteredNow && activeTransfer != null) {
                    val expectedRun = current.run
                    store.state(row.id, "waiting-network", "Waiting for Wi-Fi…")
                    activeTransfer.stop()
                    policyExecutor.execute {
                        if (activeTransfer.done.await(30, TimeUnit.SECONDS)) {
                            requeue(row.id, expectedRun)
                        }
                    }
                } else if (current.status in listOf("queued", "waiting-network", "retrying") && activeTransfer == null) {
                    val transitioningToQueued = (allowMobile || !meteredNow) && current.status == "waiting-network"
                    if (transitioningToQueued) {
                        store.state(row.id, "queued")
                    }
                    if (current.status == "queued" || transitioningToQueued) {
                        store.update(row.id, ContentValues().apply { put("nextRetry", 0L) })
                    }
                    schedule(requireNotNull(store.row(row.id)), userInitiated = false)
                }
            }
        }
        notifyChanged()
    }

    fun resume(id: Int): String {
        val row = requireNotNull(store.row(id)) { "Download no longer exists." }
        awaitStopped(id)
        return withItemLock(row.name) {
            val current = requireNotNull(store.row(id))
            check(current.status in listOf("paused", "failed", "needs-source", "waiting-network")) {
                "This download cannot be resumed."
            }
            val nextStatus = if (current.status in listOf("failed", "needs-source")) "needs-source" else "queued"
            store.state(id, nextStatus)
            if (current.status in listOf("paused", "waiting-network")) {
                schedule(requireNotNull(store.row(id)), userInitiated = true)
            }
            notifyChanged()
            nextStatus
        }
    }

    data class ResumeAllResult(
        val queuedCount: Int,
        val needsSourceItems: List<OfflineDownloadItem>
    )

    fun resumeAll(): ResumeAllResult {
        var queued = 0
        val needsSource = mutableListOf<OfflineDownloadItem>()
        store.rows().forEach { row ->
            if (row.status !in listOf("paused", "failed", "needs-source", "waiting-network")) return@forEach
            if (running[row.id] != null) return@forEach
            withItemLock(row.name) {
                val current = store.row(row.id) ?: return@withItemLock
                if (current.status !in listOf("paused", "failed", "needs-source", "waiting-network")) return@withItemLock
                if (current.status in listOf("failed", "needs-source")) {
                    store.state(row.id, "needs-source")
                    needsSource.add(store.snapshot(requireNotNull(store.row(row.id))))
                } else {
                    store.state(row.id, "queued")
                    schedule(requireNotNull(store.row(row.id)), userInitiated = true)
                    queued++
                }
            }
        }
        notifyChanged()
        return ResumeAllResult(queuedCount = queued, needsSourceItems = needsSource)
    }

    fun replaceSource(
        id: Int,
        source: Map<String, Any?>,
        userInitiated: Boolean = true,
        catalogueUpdates: Map<String, Any?> = emptyMap()
    ) {
        val old = requireNotNull(store.row(id))
        awaitStopped(id)
        withItemLock(old.name) {
            val current = requireNotNull(store.row(id))
            check(current.status in listOf("needs-source", "failed")) {
                "The transfer no longer needs a replacement source."
            }
            val data = JSONObject(current.data.toString())
            for (key in listOf(
                "uri", "headers", "expectedBytes", "expectedMimeType", "processing", "expiresAt",
                "audioUri", "audioHeaders", "audioExpectedBytes", "audioExpectedMimeType", "audioExpiresAt"
            )) {
                data.remove(key)
                if (source[key] != null) data.put(key, JSONObject.wrap(source[key]))
            }
            if (catalogueUpdates.isNotEmpty()) {
                val catalogue = data.optJSONObject("catalogue") ?: JSONObject()
                catalogueUpdates.forEach { (key, value) ->
                    if (value == null) catalogue.remove(key) else catalogue.put(key, JSONObject.wrap(value))
                }
                data.put("catalogue", catalogue)
            }
            validate(data)
            cleanup(current)
            store.update(
                id,
                ContentValues().apply {
                    put("data", data.toString())
                    put("bytes", 0)
                    put("total", -1)
                    putNull("etag")
                    putNull("modified")
                    put("audioBytes", 0)
                    put("audioTotal", -1)
                    putNull("audioEtag")
                    putNull("audioModified")
                    put("failures", 0)
                    put("nextRetry", 0)
                    putNull("run")
                    put("status", "queued")
                    putNull("error")
                    put("outputSize", 0)
                }
            )
            schedule(requireNotNull(store.row(id)), userInitiated = userInitiated)
            notifyChanged()
        }
    }

    fun remove(name: String) {
        val row = store.byName(name) ?: return
        withItemLock(name) {
            cancelledJobIds.add(row.id)
            store.state(row.id, "cancelled")
            running[row.id]?.stop()
            scheduler().cancel(schedulerId(row.id))
        }
        notifyChanged()
        awaitStopped(row.id)
        withItemLock(name) {
            cleanup(row)
            store.remove(row.id)
        }
        cancelledJobIds.remove(row.id)
        missingSince.remove(row.id)
        metrics.clear(row.id)
        dismissStoppedNotification(row.id)
        notifyChanged()
    }

    fun removeByVideoId(videoId: String) {
        store.rows().filter { it.data.optString("videoId") == videoId }.forEach { remove(it.name) }
    }

    internal fun removeById(id: Int) {
        val row = store.row(id) ?: return
        remove(row.name)
    }

    fun resolveOutputFile(fileName: String): File? {
        val row = store.byName(fileName) ?: return null
        if (row.status != "completed") return null
        val file = store.output(row)
        return if (file.isFile && file.length() == row.outputSize) file else null
    }

    fun storageUsedMB(): Double {
        val files = store.root.listFiles() ?: return 0.0
        var totalBytes = 0L
        for (file in files) {
            if (file.isFile) totalBytes += file.length()
        }
        return totalBytes / (1024.0 * 1024.0)
    }

    internal fun recoverPublication(id: Int, active: () -> Boolean = { true }): Boolean {
        val row = store.row(id) ?: return false
        if (!PublicationRecovery.eligible(row.status, row.outputSize)) return false
        if (!recovering.add(id)) return true
        try {
            val claimed = withItemLock(row.name) {
                val current = store.row(id) ?: return@withItemLock null
                if (!active() || !PublicationRecovery.eligible(current.status, current.outputSize) || !store.output(current).exists()) {
                    return@withItemLock null
                }
                store.claimPublication(id)
            } ?: return false

            PublicationRecovery.recover(
                file = store.output(claimed),
                expectedSize = claimed.outputSize,
                owns = { active() && store.owns(id, claimed.run) },
                validate = { file ->
                    MediaValidation.check(
                        file,
                        claimed.data.optJSONObject("catalogue")?.optString("format") == "audio",
                        claimed.data.optJSONObject("catalogue")?.optString("mimeType")
                    )
                },
                complete = {
                    withItemLock(row.name) {
                        if (active() && store.owns(id, claimed.run)) {
                            store.complete(id)
                            notifyChanged()
                        }
                    }
                },
                fail = {
                    withItemLock(row.name) {
                        if (active() && store.owns(id, claimed.run)) {
                            store.state(id, "failed", "Recovered media is invalid. Tap Retry to download it again.")
                            notifyChanged()
                        }
                    }
                }
            )
            return true
        } finally {
            recovering.remove(id)
        }
    }

    fun list(): List<OfflineDownloadItem> = store.rows().mapNotNull { row ->
        if (row.status == "publishing" && running[row.id] == null && !recovering.contains(row.id)) {
            publicationExecutor.execute { recoverPublication(row.id) }
        }
        val outputCorrupt = row.status == "completed" &&
            (!store.output(row).isFile || store.output(row).length() != row.outputSize)
        val orphanedActive = row.status in ACTIVE_STATUSES &&
            running[row.id] == null &&
            scheduler().getPendingJob(schedulerId(row.id)) == null
        val needsMutationCheck = row.status == "cancelled" ||
            outputCorrupt ||
            orphanedActive

        if (!needsMutationCheck) {
            missingSince.remove(row.id)
            return@mapNotNull store.snapshot(row, metrics.snapshot(row.id))
        }

        withItemLock(row.name) {
            var current = store.row(row.id) ?: return@withItemLock null
            if (current.status == "cancelled" && running[current.id] == null) {
                cleanup(current)
                store.remove(current.id)
                metrics.clear(current.id)
                return@withItemLock null
            }
            if (current.status == "completed" && (!store.output(current).isFile || store.output(current).length() != current.outputSize)) {
                val message = "The offline file is missing or changed. Retry to repair it."
                store.state(current.id, "failed", message)
                current = current.copy(status = "failed", error = message)
                metrics.clear(current.id)
            }
            if (current.status in ACTIVE_STATUSES &&
                running[current.id] == null &&
                scheduler().getPendingJob(schedulerId(current.id)) == null
            ) {
                val now = SystemClock.elapsedRealtime()
                val since = missingSince.putIfAbsent(current.id, now) ?: now
                if (now - since >= 5000) {
                    val message = "Transfer interrupted. Tap Resume to continue."
                    store.state(current.id, "paused", message)
                    current = current.copy(status = "paused", error = message)
                    metrics.clear(current.id)
                }
            } else {
                missingSince.remove(current.id)
            }
            store.snapshot(current, metrics.snapshot(current.id))
        }
    }

    companion object {
        internal val ACTIVE_STATUSES = setOf(
            "queued", "downloading", "retrying", "processing", "waiting-network", "publishing"
        )
        internal val PAUSABLE_STATUSES = ACTIVE_STATUSES - "publishing"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: NativeDownloads? = null

        fun get(context: Context): NativeDownloads =
            instance ?: synchronized(this) {
                instance ?: NativeDownloads(context.applicationContext).also { instance = it }
            }
    }
}
