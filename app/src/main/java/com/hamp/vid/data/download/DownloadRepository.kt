package com.hamp.vid.data.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.system.Os
import androidx.core.content.FileProvider
import com.hamp.vid.BuildConfig
import java.io.File
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.domain.AudioTrackSupport
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.DownloadSourceSelection
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class ResumeAllSummary(
    val queuedCount: Int,
    val refreshingCount: Int
)

class DownloadRepository(
    context: Context,
    private val youTubeRepository: YouTubeRepository
) {
    private val appContext = context.applicationContext
    private val native = NativeDownloads.get(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _downloads = MutableStateFlow<List<OfflineDownloadItem>>(emptyList())
    val downloads: StateFlow<List<OfflineDownloadItem>> = _downloads.asStateFlow()

    private val _storageUsedMB = MutableStateFlow<Double?>(null)
    val storageUsedMB: StateFlow<Double?> = _storageUsedMB.asStateFlow()

    private val recoveringJobs = ConcurrentHashMap.newKeySet<Int>()
    private val autoRecoveryAttempts = ConcurrentHashMap<Int, Int>()
    private val failedClientsByJob = ConcurrentHashMap<Int, MutableSet<String>>()
    private val refreshMutex = kotlinx.coroutines.sync.Mutex()
    private val resumeAllRefreshSemaphore = Semaphore(permits = 2)
    private var watchdogJob: Job? = null

    init {
        scope.launch {
            refreshDownloadsInternal()
            native.updates.conflate().collect {
                refreshDownloadsInternal()
            }
        }
    }

    fun close() {
        watchdogJob?.cancel()
        watchdogJob = null
        scope.coroutineContext[Job]?.cancel()
    }

    /**
     * Runs repository-owned post-enqueue work (e.g., offline captions/comments caching)
     * on the download repository scope so leaving the player does not cancel it.
     */
    fun launchBackgroundTask(block: suspend () -> Unit): Job = scope.launch {
        block()
    }

    internal fun handleNotificationRetry(jobId: Int) {
        autoRecoveryAttempts.remove(jobId)
        failedClientsByJob.remove(jobId)
        scope.launch {
            val item = _downloads.value.firstOrNull { it.id == jobId }
                ?: runCatching { native.list().firstOrNull { it.id == jobId } }.getOrNull()
            if (item != null && item.status == "needs-source" && recoveringJobs.add(item.id)) {
                try {
                    recoverSourceForJob(item, userInitiated = true)
                } finally {
                    recoveringJobs.remove(item.id)
                    refreshDownloadsInternal()
                }
            } else {
                refreshDownloadsInternal()
            }
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        refreshDownloadsInternal()
    }

    private suspend fun refreshDownloadsInternal() {
        refreshMutex.lock()
        val items = try {
            val loaded = runCatching { native.list() }.getOrElse { _downloads.value }
            _downloads.value = loaded
            _storageUsedMB.value = runCatching { native.storageUsedMB() }.getOrNull()

            // Prune retry counters and failed-client history ONLY for deleted/completed/cancelled jobs
            // so a job transitioning needs-source -> queued -> needs-source keeps its retry budget!
            val trackedJobIds = trackedRetryJobIds(loaded)
            autoRecoveryAttempts.keys.removeAll { it !in trackedJobIds }
            failedClientsByJob.keys.removeAll { it !in trackedJobIds }

            val hasActiveOrOrphanWatch = loaded.any {
                it.status in NativeDownloads.ACTIVE_STATUSES
            }
            if (hasActiveOrOrphanWatch) {
                ensureActiveWatchdog()
            } else {
                watchdogJob?.cancel()
                watchdogJob = null
            }
            loaded
        } finally {
            refreshMutex.unlock()
        }

        items.filter { it.status == "needs-source" }.forEach { item ->
            parseFailedClientFromError(item.error)?.let { failedClient ->
                failedClientsByJob.computeIfAbsent(item.id) {
                    java.util.Collections.synchronizedSet(mutableSetOf())
                }.add(failedClient)
            }
            val attempts = autoRecoveryAttempts[item.id] ?: 0
            if (attempts >= MAX_AUTO_RECOVERY_ATTEMPTS) return@forEach
            if (recoveringJobs.add(item.id)) {
                autoRecoveryAttempts[item.id] = attempts + 1
                scope.launch {
                    try {
                        recoverSourceForJob(item, userInitiated = false)
                    } finally {
                        recoveringJobs.remove(item.id)
                        refreshDownloadsInternal()
                    }
                }
            }
        }
    }

    private fun ensureActiveWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                delay(5000L)
                val stillActive = _downloads.value.any { it.status in NativeDownloads.ACTIVE_STATUSES }
                if (!stillActive) break
                refreshDownloadsInternal()
            }
        }
    }

    private suspend fun recoverSourceForJob(item: OfflineDownloadItem, userInitiated: Boolean): Boolean {
        val format = DownloadFormat.fromKey(item.format)
        val spec = DownloadRequestSpec(
            format = format,
            targetHeight = item.resolutionHeight,
            preferredFormatId = item.targetFormatId,
            audioTrackKey = item.audioTrackKey,
            audioLanguage = item.audioLanguage,
            audioBitrateKbps = item.audioBitrateKbps,
            includeCaptions = item.includeCaptions,
            captionTrackIds = item.captionTrackIds,
            saveComments = item.saveComments
        )
        val excluded = failedClientsByJob[item.id]?.toSet().orEmpty()
        val details = runCatching {
            youTubeRepository.fetchYouTubeVideo(
                id = item.videoId,
                purpose = if (format == DownloadFormat.AUDIO) ResolutionPurpose.DOWNLOAD_AUDIO else ResolutionPurpose.DOWNLOAD_VIDEO,
                forceRefresh = true,
                excludeClients = excluded
            )
        }.getOrNull() ?: return false

        val plan = resolveTransferPlan(item.videoId, details, spec) ?: return false
        return runCatching {
            native.replaceSource(
                id = item.id,
                source = plan.toSourceMap(),
                userInitiated = userInitiated,
                catalogueUpdates = plan.toCatalogueUpdates()
            )
            true
        }.getOrDefault(false)
    }

    private data class TransferPlan(
        val fileName: String,
        val uri: String,
        val headers: Map<String, String>,
        val expiresAt: Long?,
        val expectedMimeType: String,
        val expectedBytes: Long?,
        val processing: String?,
        val catalogueMimeType: String,
        val audioUri: String? = null,
        val audioHeaders: Map<String, String> = emptyMap(),
        val audioExpiresAt: Long? = null,
        val audioExpectedMimeType: String? = null,
        val audioExpectedBytes: Long? = null,
        val resolutionHeight: Int? = null,
        val audioBitrateKbps: Int? = null,
        val audioLanguage: String? = null,
        val audioTrackKey: String? = null,
        val audioTrackLabel: String? = null,
        val targetFormatId: String? = null
    ) {
        fun toSourceMap(): Map<String, Any?> = mapOf(
            "uri" to uri,
            "headers" to headers,
            "expectedBytes" to expectedBytes,
            "expectedMimeType" to expectedMimeType,
            "processing" to processing,
            "expiresAt" to expiresAt,
            "audioUri" to audioUri,
            "audioHeaders" to audioHeaders.takeIf { audioUri != null },
            "audioExpectedBytes" to audioExpectedBytes,
            "audioExpectedMimeType" to audioExpectedMimeType,
            "audioExpiresAt" to audioExpiresAt
        )

        fun toCatalogueUpdates(): Map<String, Any?> = buildMap {
            put("mimeType", catalogueMimeType)
            put("resolutionHeight", resolutionHeight)
            put("audioBitrateKbps", audioBitrateKbps)
            put("audioLanguage", audioLanguage?.takeIf { it.isNotBlank() })
            put("audioTrackKey", audioTrackKey?.takeIf { it.isNotBlank() })
            put("audioTrackLabel", audioTrackLabel?.takeIf { it.isNotBlank() })
            put("targetFormatId", targetFormatId?.takeIf { it.isNotBlank() })
        }
    }

    private suspend fun resolveTransferPlan(
        videoId: String,
        initialDetails: LiveVideoDetails,
        spec: DownloadRequestSpec
    ): TransferPlan? {
        val format = spec.format
        val requestedAudioKey = spec.audioTrackKey?.takeIf { it.isNotBlank() }
            ?: spec.audioLanguage?.takeIf { it.isNotBlank() }
        val now = System.currentTimeMillis()
        var selection: DownloadSourceSelection? = MediaSelection.selectDownloadSource(
            sources = initialDetails.nativePlaybackCandidates,
            format = format,
            now = now,
            targetHeight = spec.targetHeight,
            preferredFormatId = spec.preferredFormatId,
            preferredAudioTrackKey = requestedAudioKey,
            targetAudioBitrateKbps = spec.audioBitrateKbps
        )
        var latestDetails = initialDetails
        fun isExpiringWithin(sel: DownloadSourceSelection?, windowMs: Long): Boolean {
            if (sel == null) return true
            val refNow = System.currentTimeMillis()
            val vExp = sel.source.expiresAt != null && sel.source.expiresAt <= refNow + windowMs
            val aExp = sel.audioSource?.expiresAt != null && sel.audioSource.expiresAt <= refNow + windowMs
            return vExp || aExp
        }
        val isExpiringSoon = isExpiringWithin(selection, 60_000L)
        val onlyLowResProgressive = selection != null &&
            format == DownloadFormat.MP4 &&
            !selection.requiresMux &&
            (spec.targetHeight == null || spec.targetHeight > 360) &&
            spec.preferredFormatId == null &&
            (selection.source.height ?: 0) <= 360

        if (selection == null || isExpiringSoon || onlyLowResProgressive) {
            val purpose = if (format == DownloadFormat.AUDIO) {
                ResolutionPurpose.DOWNLOAD_AUDIO
            } else {
                ResolutionPurpose.DOWNLOAD_VIDEO
            }
            val fetched = runCatching {
                youTubeRepository.fetchYouTubeVideo(videoId, purpose, forceRefresh = true)
            }.getOrNull()
            if (fetched != null) {
                val refreshedSelection = MediaSelection.selectDownloadSource(
                    sources = fetched.nativePlaybackCandidates,
                    format = format,
                    targetHeight = spec.targetHeight,
                    preferredFormatId = spec.preferredFormatId,
                    preferredAudioTrackKey = requestedAudioKey,
                    targetAudioBitrateKbps = spec.audioBitrateKbps
                )
                if (refreshedSelection != null &&
                    (selection == null || isExpiringSoon || refreshedSelection.requiresMux ||
                        (refreshedSelection.source.height ?: 0) > (selection.source.height ?: 0))
                ) {
                    latestDetails = fetched
                    selection = refreshedSelection
                }
            }
        }

        if (isExpiringWithin(selection, 15_000L)) {
            selection = null
        }

        if (selection != null) {
            val ext = selection.extension
            val expectedBytes = selection.source.contentLength?.toLongOrNull()?.takeIf { it > 0 }
            val pairedAudio = selection.audioSource
            val audioMetaSource = if (format == DownloadFormat.AUDIO) selection.source else pairedAudio
            val resolvedHeight = if (format == DownloadFormat.MP4) selection.source.height ?: spec.targetHeight else null
            val resolvedKbps = audioMetaSource?.bitrate?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }
                ?: spec.audioBitrateKbps
            val resolvedAudioLang = audioMetaSource?.audioLanguage ?: spec.audioLanguage
            val resolvedAudioKey = audioMetaSource?.let { AudioTrackSupport.trackKey(it) } ?: spec.audioTrackKey
            val resolvedAudioLabel = audioMetaSource?.audioTrackDisplayName
            val resolvedFileName = suggestQualifiedFileName(
                videoId = videoId,
                extension = ext,
                height = resolvedHeight,
                audioBitrateKbps = if (format == DownloadFormat.AUDIO) resolvedKbps else null,
                audioLang = resolvedAudioLang,
                fps = if (format == DownloadFormat.MP4) selection.source.fps else null,
                formatId = selection.source.formatId ?: spec.preferredFormatId
            )
            if (selection.requiresMux && pairedAudio != null) {
                val audioBytes = pairedAudio.contentLength?.toLongOrNull()?.takeIf { it > 0 }
                return TransferPlan(
                    fileName = resolvedFileName,
                    uri = selection.source.uri,
                    headers = selection.source.headers,
                    expiresAt = selection.source.expiresAt,
                    expectedMimeType = selection.mimeType,
                    expectedBytes = expectedBytes,
                    processing = "mux-av",
                    catalogueMimeType = selection.mimeType,
                    audioUri = pairedAudio.uri,
                    audioHeaders = pairedAudio.headers,
                    audioExpiresAt = pairedAudio.expiresAt,
                    audioExpectedMimeType = pairedAudio.mimeType ?: "audio/mp4",
                    audioExpectedBytes = audioBytes,
                    resolutionHeight = resolvedHeight,
                    audioBitrateKbps = resolvedKbps,
                    audioLanguage = resolvedAudioLang,
                    audioTrackKey = resolvedAudioKey,
                    audioTrackLabel = resolvedAudioLabel,
                    targetFormatId = selection.source.formatId ?: spec.preferredFormatId
                )
            }
            return TransferPlan(
                fileName = resolvedFileName,
                uri = selection.source.uri,
                headers = selection.source.headers,
                expiresAt = selection.source.expiresAt,
                expectedMimeType = selection.mimeType,
                expectedBytes = expectedBytes,
                processing = null,
                catalogueMimeType = selection.mimeType,
                resolutionHeight = resolvedHeight,
                audioBitrateKbps = resolvedKbps,
                audioLanguage = resolvedAudioLang,
                audioTrackKey = resolvedAudioKey,
                audioTrackLabel = resolvedAudioLabel,
                targetFormatId = selection.source.formatId ?: spec.preferredFormatId
            )
        }

        if (format == DownloadFormat.AUDIO) {
            var mp4 = MediaSelection.selectDownloadSource(
                sources = latestDetails.nativePlaybackCandidates,
                format = DownloadFormat.MP4,
                preferredAudioTrackKey = requestedAudioKey,
                targetAudioBitrateKbps = spec.audioBitrateKbps
            )
            if (mp4 == null || isExpiringWithin(mp4, 60_000L)) {
                val refreshed = runCatching {
                    youTubeRepository.fetchYouTubeVideo(videoId, ResolutionPurpose.DOWNLOAD_VIDEO, forceRefresh = true)
                }.getOrNull()
                if (refreshed != null) {
                    val freshMp4 = MediaSelection.selectDownloadSource(
                        sources = refreshed.nativePlaybackCandidates,
                        format = DownloadFormat.MP4,
                        preferredAudioTrackKey = requestedAudioKey,
                        targetAudioBitrateKbps = spec.audioBitrateKbps
                    )
                    if (freshMp4 != null) mp4 = freshMp4
                }
            }
            if (mp4 != null && !isExpiringWithin(mp4, 15_000L)) {
                val audioOnlyCandidate = mp4.audioSource ?: mp4.source
                val usesDirectAudio = mp4.audioSource != null
                val expectedBytes = audioOnlyCandidate.contentLength?.toLongOrNull()?.takeIf { it > 0 }
                val resolvedKbps = if (usesDirectAudio) {
                    audioOnlyCandidate.bitrate?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }
                        ?: spec.audioBitrateKbps
                } else {
                    // Progressive MP4 bitrate combines video + audio; do not store it as audioBitrateKbps.
                    spec.audioBitrateKbps
                }
                val resolvedAudioLang = audioOnlyCandidate.audioLanguage ?: spec.audioLanguage
                val resolvedFormatId = audioOnlyCandidate.formatId ?: spec.preferredFormatId
                return TransferPlan(
                    fileName = suggestQualifiedFileName(
                        videoId = videoId,
                        extension = "m4a",
                        audioBitrateKbps = resolvedKbps,
                        audioLang = resolvedAudioLang,
                        formatId = resolvedFormatId
                    ),
                    uri = audioOnlyCandidate.uri,
                    headers = audioOnlyCandidate.headers,
                    expiresAt = audioOnlyCandidate.expiresAt,
                    expectedMimeType = if (usesDirectAudio) (audioOnlyCandidate.mimeType ?: "audio/mp4") else "video/mp4",
                    expectedBytes = expectedBytes,
                    processing = if (usesDirectAudio) null else "extract-audio",
                    catalogueMimeType = "audio/mp4",
                    audioBitrateKbps = resolvedKbps,
                    audioLanguage = resolvedAudioLang,
                    audioTrackKey = AudioTrackSupport.trackKey(audioOnlyCandidate),
                    audioTrackLabel = audioOnlyCandidate.audioTrackDisplayName,
                    targetFormatId = resolvedFormatId
                )
            }
        }
        return null
    }

    suspend fun startDownload(details: LiveVideoDetails, format: DownloadFormat): Result<OfflineDownloadItem> =
        startDownload(details, DownloadRequestSpec(format = format))

    suspend fun startDownload(details: LiveVideoDetails, spec: DownloadRequestSpec): Result<OfflineDownloadItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                val format = spec.format
                val plan = resolveTransferPlan(details.id, details, spec)
                    ?: error(
                        "No compatible ${if (format == DownloadFormat.AUDIO) "audio file" else "MP4 with audio"} source was resolved. Please retry."
                    )
                val epoch = native.epoch()
                val json = JSONObject().apply {
                    put("videoId", details.id)
                    put("fileName", plan.fileName)
                    put("uri", plan.uri)
                    if (plan.headers.isNotEmpty()) put("headers", JSONObject(plan.headers))
                    if (plan.expectedBytes != null) put("expectedBytes", plan.expectedBytes)
                    put("expectedMimeType", plan.expectedMimeType)
                    if (plan.processing != null) put("processing", plan.processing)
                    if (plan.expiresAt != null) put("expiresAt", plan.expiresAt)
                    if (plan.audioUri != null) {
                        put("audioUri", plan.audioUri)
                        if (plan.audioHeaders.isNotEmpty()) put("audioHeaders", JSONObject(plan.audioHeaders))
                        if (plan.audioExpectedBytes != null) put("audioExpectedBytes", plan.audioExpectedBytes)
                        if (plan.audioExpectedMimeType != null) put("audioExpectedMimeType", plan.audioExpectedMimeType)
                        if (plan.audioExpiresAt != null) put("audioExpiresAt", plan.audioExpiresAt)
                    }
                    put(
                        "catalogue",
                        JSONObject().apply {
                            put("title", details.title)
                            put("channel", details.channel)
                            put("thumbnail", details.thumbnail)
                            put("duration", details.duration)
                            put("format", format.key)
                            put("mimeType", plan.catalogueMimeType)
                            put("downloadedAt", System.currentTimeMillis())
                            plan.resolutionHeight?.let { put("resolutionHeight", it) }
                            plan.audioBitrateKbps?.let { put("audioBitrateKbps", it) }
                            plan.audioLanguage?.takeIf { it.isNotBlank() }?.let { put("audioLanguage", it) }
                            plan.audioTrackKey?.takeIf { it.isNotBlank() }?.let { put("audioTrackKey", it) }
                            plan.audioTrackLabel?.takeIf { it.isNotBlank() }?.let { put("audioTrackLabel", it) }
                            plan.targetFormatId?.takeIf { it.isNotBlank() }?.let { put("targetFormatId", it) }
                            put("includeCaptions", spec.includeCaptions)
                            if (spec.captionTrackIds.isNotEmpty()) {
                                put("captionTrackIds", JSONArray(spec.captionTrackIds))
                            }
                            put("saveComments", spec.saveComments)
                        }
                    )
                }
                val item = native.enqueue(json, epoch)
                autoRecoveryAttempts.remove(item.id)
                failedClientsByJob.remove(item.id)
                refreshDownloadsInternal()
                item
            }
        }

    suspend fun pauseDownload(id: Int) = withContext(Dispatchers.IO) {
        native.pause(id)
        refreshDownloadsInternal()
    }

    suspend fun pauseAllDownloads(): Int = withContext(Dispatchers.IO) {
        val paused = native.pauseAll()
        refreshDownloadsInternal()
        paused
    }

    suspend fun clearQueueDownloads(): Int = withContext(Dispatchers.IO) {
        val cleared = native.clearQueue()
        refreshDownloadsInternal()
        cleared
    }

    suspend fun renameDownloadTitle(id: Int, newTitle: String): Boolean = withContext(Dispatchers.IO) {
        val updated = native.renameDisplayTitle(id, newTitle)
        if (updated) refreshDownloadsInternal()
        updated
    }

    suspend fun markHasCaptions(videoId: String, hasCaptions: Boolean) = withContext(Dispatchers.IO) {
        if (native.updateHasCaptions(videoId, hasCaptions) > 0) {
            refreshDownloadsInternal()
        }
    }

    suspend fun resumeOrRetryDownload(item: OfflineDownloadItem) = withContext(Dispatchers.IO) {
        if (!recoveringJobs.add(item.id)) {
            return@withContext
        }
        autoRecoveryAttempts.remove(item.id)
        failedClientsByJob.remove(item.id)
        try {
            val nextStatus = native.resume(item.id)
            if (nextStatus == "needs-source") {
                val recovered = recoverSourceForJob(item, userInitiated = true)
                if (!recovered) {
                    error("Could not refresh expired media link. Open the video and try again.")
                }
            }
        } finally {
            recoveringJobs.remove(item.id)
            refreshDownloadsInternal()
        }
    }

    suspend fun applyNetworkPolicyChange() = withContext(Dispatchers.IO) {
        native.applyNetworkPolicyChange()
        refreshDownloadsInternal()
    }

    suspend fun resumeAllDownloads(): ResumeAllSummary = withContext(Dispatchers.IO) {
        val result = native.resumeAll()
        var refreshing = 0
        result.needsSourceItems.forEach { item ->
            autoRecoveryAttempts.remove(item.id)
            failedClientsByJob.remove(item.id)
            if (recoveringJobs.add(item.id)) {
                refreshing++
                scope.launch {
                    try {
                        resumeAllRefreshSemaphore.withPermit {
                            recoverSourceForJob(item, userInitiated = true)
                        }
                    } finally {
                        recoveringJobs.remove(item.id)
                        refreshDownloadsInternal()
                    }
                }
            }
        }
        refreshDownloadsInternal()
        ResumeAllSummary(
            queuedCount = result.queuedCount,
            refreshingCount = refreshing
        )
    }

    suspend fun removeDownload(fileName: String) = withContext(Dispatchers.IO) {
        native.remove(fileName)
        refreshDownloadsInternal()
    }

    suspend fun removeDownloadsByVideoId(videoId: String) = withContext(Dispatchers.IO) {
        native.removeByVideoId(videoId)
        refreshDownloadsInternal()
    }

    suspend fun clearAllDownloads(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            native.clearAll()
            refreshDownloadsInternal()
        }
    }

    fun suggestedExportName(item: OfflineDownloadItem): String {
        val ext = item.fileName.substringAfterLast('.', "").lowercase().ifBlank {
            if (item.mimeType?.startsWith("audio/") == true) "m4a" else "mp4"
        }
        return buildReadableExportFileName(
            title = item.effectiveTitle,
            channel = item.channel,
            fallbackId = item.videoId,
            extension = ext
        )
    }

    fun prepareReadableExportFile(context: Context, item: OfflineDownloadItem): Result<Pair<File, String>> =
        runCatching {
            val source = native.resolveOutputFile(item.fileName)
                ?: error("The offline file could not be found on disk.")
            val exportName = suggestedExportName(item)
            val exportDir = File(context.cacheDir, EXPORT_CACHE_DIR).apply { mkdirs() }
            pruneStaleExports(exportDir)
            val stagedFile = File(exportDir, exportName)
            if (stagedFile.exists() && stagedFile.length() == source.length()) {
                return@runCatching stagedFile to exportName
            }
            if (stagedFile.exists()) {
                stagedFile.delete()
            }
            val linked = runCatching {
                Os.link(source.absolutePath, stagedFile.absolutePath)
                true
            }.getOrDefault(false)
            if (!linked) {
                source.inputStream().use { input ->
                    stagedFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
            stagedFile to exportName
        }

    fun exportCompletedDownload(context: Context, item: OfflineDownloadItem): Result<Unit> = runCatching {
        val (exportFile, exportName) = prepareReadableExportFile(context, item).getOrThrow()
        launchExportChooser(context, item, exportFile, exportName)
    }

    fun launchExportChooser(
        context: Context,
        item: OfflineDownloadItem,
        exportFile: File,
        exportName: String
    ) {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            exportFile
        )
        val mime = item.mimeType ?: if (exportName.endsWith(".m4a")) "audio/mp4" else "video/mp4"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, item.effectiveTitle)
            putExtra(Intent.EXTRA_TITLE, exportName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Export $exportName").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun copyCompletedDownloadToUri(
        context: Context,
        item: OfflineDownloadItem,
        targetUri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = native.resolveOutputFile(item.fileName)
                ?: error("The offline file could not be found on disk.")
            val exportName = suggestedExportName(item)
            val output = context.contentResolver.openOutputStream(targetUri)
                ?: error("Could not open destination file for writing.")
            output.use { outStream ->
                source.inputStream().use { inStream ->
                    inStream.copyTo(outStream, bufferSize = 64 * 1024)
                }
            }
            exportName
        }
    }

    private fun pruneStaleExports(exportDir: File) {
        val cutoff = System.currentTimeMillis() - EXPORT_CACHE_TTL_MS
        exportDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        internal const val MAX_AUTO_RECOVERY_ATTEMPTS = 2
        private const val EXPORT_CACHE_DIR = "exports"
        private const val EXPORT_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        private val FAILED_CLIENT_REGEX = Regex("""\bclient\s+([A-Z0-9_]{2,40})\b""")
        private val ILLEGAL_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]+""")
        private val MULTI_SPACE_REGEX = Regex("""\s+""")

        internal fun trackedRetryJobIds(items: List<OfflineDownloadItem>): Set<Int> =
            items.asSequence()
                .filter { it.status != "completed" && it.status != "cancelled" }
                .map { it.id }
                .toSet()

        internal fun parseFailedClientFromError(error: String?): String? {
            if (error.isNullOrBlank()) return null
            return FAILED_CLIENT_REGEX.find(error)?.groupValues?.getOrNull(1)
        }

        fun buildReadableExportFileName(
            title: String?,
            channel: String?,
            fallbackId: String,
            extension: String
        ): String {
            val cleanExt = extension.trim().trimStart('.').lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: "mp4"
            val cleanTitle = sanitizeFileSegment(title)
            val cleanChannel = sanitizeFileSegment(channel)
            val baseRaw = when {
                cleanTitle.isNotBlank() && cleanChannel.isNotBlank() &&
                    !cleanTitle.contains(cleanChannel, ignoreCase = true) -> "$cleanTitle - $cleanChannel"
                cleanTitle.isNotBlank() -> cleanTitle
                cleanChannel.isNotBlank() -> "$cleanChannel - ${sanitizeFileSegment(fallbackId).ifBlank { "video" }}"
                else -> sanitizeFileSegment(fallbackId).ifBlank { "hampvid_media" }
            }
            val capped = baseRaw.take(96).trimEnd(' ', '.', '-', '_')
                .ifBlank { sanitizeFileSegment(fallbackId).ifBlank { "hampvid_media" } }
            return "$capped.$cleanExt"
        }

        private fun sanitizeFileSegment(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return raw
                .replace(ILLEGAL_FILENAME_CHARS, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .trimEnd('.', ' ')
        }

        fun suggestFileName(videoId: String, extension: String): String = when {
            extension == "audio" -> "$videoId.m4a"
            extension in setOf("m4a", "webm", "mp3", "ogg") -> "$videoId.$extension"
            else -> "$videoId.mp4"
        }

        fun suggestQualifiedFileName(
            videoId: String,
            extension: String,
            height: Int? = null,
            audioBitrateKbps: Int? = null,
            audioLang: String? = null,
            fps: Int? = null,
            formatId: String? = null
        ): String {
            val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "").take(20).ifBlank { "media" }
            val ext = when {
                extension == "audio" -> "m4a"
                extension in setOf("m4a", "webm", "mp3", "ogg", "mp4") -> extension
                else -> "mp4"
            }
            val safeLang = audioLang
                ?.let { AudioTrackSupport.baseLanguage(it) ?: it }
                ?.lowercase()
                ?.replace(Regex("[^a-z0-9-]"), "")
                ?.replace('-', '_')
                ?.take(12)
                ?.takeIf { it.isNotBlank() }
            val safeFormatId = formatId
                ?.replace(Regex("[^A-Za-z0-9_-]"), "")
                ?.take(12)
                ?.takeIf { it.isNotBlank() }
            val parts = mutableListOf(safeId)
            if (height != null && height > 0) {
                parts.add(if (fps != null && fps > 30) "${height}p${fps}" else "${height}p")
            } else if (audioBitrateKbps != null && audioBitrateKbps > 0) {
                parts.add("a${audioBitrateKbps}k")
            }
            if (safeFormatId != null) {
                parts.add("f$safeFormatId")
            }
            if (safeLang != null) {
                parts.add(safeLang)
            }
            val base = parts.joinToString("_").take(170).trimEnd('_', '.', '-')
            return "$base.$ext"
        }
    }
}
