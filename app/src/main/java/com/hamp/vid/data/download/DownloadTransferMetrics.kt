package com.hamp.vid.data.download

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

data class LiveTransferMetrics(
    val phase: String? = null,
    val bytes: Long = 0L,
    val total: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val updatedAtMs: Long = 0L,
    val videoBytes: Long = 0L,
    val videoTotal: Long = -1L,
    val audioBytes: Long = 0L,
    val audioTotal: Long = -1L,
    val hasStreamSnapshot: Boolean = false
)

data class CombinedProgressResult(
    val bytes: Long,
    val total: Long,
    val progress: Float,
    val indeterminate: Boolean
)

/**
 * Computes download progress for single-stream and mux-av transfers without stalling at 0%
 * when one of the two adaptive streams omits Content-Length.
 */
object DownloadProgressCalculator {
    fun compute(
        status: String,
        isMux: Boolean,
        videoBytes: Long,
        videoTotal: Long,
        audioBytes: Long,
        audioTotal: Long
    ): CombinedProgressResult {
        val safeVideoBytes = videoBytes.coerceAtLeast(0L)
        val safeAudioBytes = if (isMux) audioBytes.coerceAtLeast(0L) else 0L
        val combinedBytes = safeVideoBytes + safeAudioBytes

        if (status == "completed") {
            val total = when {
                isMux && videoTotal > 0L && audioTotal > 0L -> videoTotal + audioTotal
                !isMux && videoTotal > 0L -> videoTotal
                else -> combinedBytes.coerceAtLeast(0L)
            }
            return CombinedProgressResult(
                bytes = combinedBytes,
                total = total,
                progress = 1f,
                indeterminate = false
            )
        }

        if (status == "processing" || status == "publishing") {
            val total = when {
                isMux && videoTotal > 0L && audioTotal > 0L -> videoTotal + audioTotal
                !isMux && videoTotal > 0L -> videoTotal
                else -> -1L
            }
            return CombinedProgressResult(
                bytes = combinedBytes,
                total = total,
                progress = 0.99f,
                indeterminate = true
            )
        }

        if (!isMux) {
            return if (videoTotal > 0L) {
                CombinedProgressResult(
                    bytes = safeVideoBytes,
                    total = videoTotal,
                    progress = (safeVideoBytes.toFloat() / videoTotal.toFloat()).coerceIn(0f, 0.99f),
                    indeterminate = false
                )
            } else {
                CombinedProgressResult(
                    bytes = safeVideoBytes,
                    total = -1L,
                    progress = 0f,
                    indeterminate = true
                )
            }
        }

        // Mux-av transfer: both totals known gives exact combined ratio.
        if (videoTotal > 0L && audioTotal > 0L) {
            val total = videoTotal + audioTotal
            return CombinedProgressResult(
                bytes = combinedBytes,
                total = total,
                progress = (combinedBytes.toFloat() / total.toFloat()).coerceIn(0f, 0.99f),
                indeterminate = false
            )
        }

        // If only video total is known, weight video at 85% and audio tail at up to 14%.
        if (videoTotal > 0L) {
            val videoFrac = (safeVideoBytes.toFloat() / videoTotal.toFloat()).coerceIn(0f, 1f)
            val audioBonus = if (safeAudioBytes > 0L) 0.07f else 0f
            return CombinedProgressResult(
                bytes = combinedBytes,
                total = -1L,
                progress = (videoFrac * 0.85f + audioBonus).coerceIn(0f, 0.99f),
                indeterminate = safeVideoBytes >= videoTotal && audioTotal <= 0L
            )
        }

        // If only audio total is known, track audio progress directly once reached.
        if (audioTotal > 0L && safeAudioBytes > 0L) {
            val audioFrac = (safeAudioBytes.toFloat() / audioTotal.toFloat()).coerceIn(0f, 1f)
            return CombinedProgressResult(
                bytes = combinedBytes,
                total = -1L,
                progress = (0.5f + audioFrac * 0.49f).coerceIn(0f, 0.99f),
                indeterminate = false
            )
        }

        return CombinedProgressResult(
            bytes = combinedBytes,
            total = -1L,
            progress = 0f,
            indeterminate = true
        )
    }
}

/**
 * Pure, thread-safe in-memory tracker for rolling transfer speed (bytes/sec), ETA,
 * and active stage ("video", "audio", "muxing", "validating", "publishing").
 * Avoids writing noisy progress ticks to SQLite.
 */
class DownloadTransferMetrics(
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private class JobSample {
        var phase: String? = null
        var lastBytes: Long = 0L
        var lastTotal: Long = -1L
        var lastSampleMs: Long = 0L
        var smoothedBytesPerSec: Double = 0.0
        var videoBytes: Long = 0L
        var videoTotal: Long = -1L
        var audioBytes: Long = 0L
        var audioTotal: Long = -1L
        var hasStreamSnapshot: Boolean = false
    }

    private val entries = ConcurrentHashMap<Int, JobSample>()

    fun setPhase(jobId: Int, phase: String) {
        val now = clockMs()
        val sample = entries.computeIfAbsent(jobId) { JobSample() }
        synchronized(sample) {
            if (sample.phase != phase) {
                sample.phase = phase
                sample.smoothedBytesPerSec = 0.0
            }
            sample.lastSampleMs = now
        }
    }

    fun recordBytes(jobId: Int, phase: String, combinedBytes: Long, combinedTotal: Long) {
        val now = clockMs()
        val sample = entries.computeIfAbsent(jobId) { JobSample() }
        synchronized(sample) {
            updateRateLocked(sample, now, phase, combinedBytes, combinedTotal)
        }
    }

    fun recordStreamBytes(
        jobId: Int,
        phase: String,
        videoBytes: Long,
        videoTotal: Long,
        audioBytes: Long,
        audioTotal: Long,
        combinedBytes: Long,
        combinedTotal: Long
    ) {
        val now = clockMs()
        val sample = entries.computeIfAbsent(jobId) { JobSample() }
        synchronized(sample) {
            sample.videoBytes = videoBytes.coerceAtLeast(0L)
            sample.videoTotal = videoTotal
            sample.audioBytes = audioBytes.coerceAtLeast(0L)
            sample.audioTotal = audioTotal
            sample.hasStreamSnapshot = true
            updateRateLocked(sample, now, phase, combinedBytes, combinedTotal)
        }
    }

    private fun updateRateLocked(
        sample: JobSample,
        now: Long,
        phase: String,
        combinedBytes: Long,
        combinedTotal: Long
    ) {
        val prevBytes = sample.lastBytes
        val prevTime = sample.lastSampleMs
        val phaseChanged = sample.phase != phase
        sample.phase = phase
        sample.lastTotal = combinedTotal
        if (phaseChanged || prevTime <= 0L || combinedBytes < prevBytes) {
            sample.lastBytes = combinedBytes.coerceAtLeast(0L)
            sample.lastSampleMs = now
            sample.smoothedBytesPerSec = 0.0
            return
        }
        val elapsedMs = now - prevTime
        if (elapsedMs >= MIN_SAMPLE_WINDOW_MS) {
            val deltaBytes = (combinedBytes - prevBytes).coerceAtLeast(0L)
            val instantRate = (deltaBytes.toDouble() * 1000.0) / elapsedMs.toDouble()
            sample.smoothedBytesPerSec = if (sample.smoothedBytesPerSec <= 0.0) {
                instantRate
            } else {
                // EMA favors responsiveness without jittery spikes.
                sample.smoothedBytesPerSec * 0.65 + instantRate * 0.35
            }
            sample.lastBytes = combinedBytes
            sample.lastSampleMs = now
        }
    }

    fun snapshot(jobId: Int): LiveTransferMetrics? {
        val sample = entries[jobId] ?: return null
        val now = clockMs()
        return synchronized(sample) {
            val stale = sample.lastSampleMs > 0L && (now - sample.lastSampleMs) > STALE_RATE_MS
            val speed = if (stale || sample.phase in NON_NETWORK_PHASES) {
                0L
            } else {
                sample.smoothedBytesPerSec.toLong().coerceAtLeast(0L)
            }
            val eta = if (speed > 0L && sample.lastTotal > 0L && sample.lastTotal > sample.lastBytes) {
                ceil((sample.lastTotal - sample.lastBytes).toDouble() / speed.toDouble()).toLong().coerceAtLeast(1L)
            } else {
                null
            }
            LiveTransferMetrics(
                phase = sample.phase,
                bytes = sample.lastBytes,
                total = sample.lastTotal,
                speedBytesPerSec = speed,
                etaSeconds = eta,
                updatedAtMs = sample.lastSampleMs,
                videoBytes = sample.videoBytes,
                videoTotal = sample.videoTotal,
                audioBytes = sample.audioBytes,
                audioTotal = sample.audioTotal,
                hasStreamSnapshot = sample.hasStreamSnapshot
            )
        }
    }

    fun clear(jobId: Int) {
        entries.remove(jobId)
    }

    fun clearAll() {
        entries.clear()
    }

    companion object {
        private const val MIN_SAMPLE_WINDOW_MS = 200L
        private const val STALE_RATE_MS = 5_000L
        private val NON_NETWORK_PHASES = setOf("muxing", "validating", "publishing")
    }
}
