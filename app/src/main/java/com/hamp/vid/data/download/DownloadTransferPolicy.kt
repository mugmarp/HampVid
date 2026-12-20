package com.hamp.vid.data.download

import android.app.job.JobInfo
import kotlin.math.ceil

enum class DownloadGateDecision {
    ALLOW,
    WAIT_UNMETERED,
    WAIT_SLOT
}

object DownloadConcurrencyPolicy {
    fun requiredJobNetworkType(allowMobileData: Boolean): Int =
        if (allowMobileData) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED

    fun canStartDownload(
        isMetered: Boolean,
        allowMobileData: Boolean,
        activeCount: Int,
        maxWifi: Int,
        maxCellular: Int
    ): DownloadGateDecision {
        if (isMetered && !allowMobileData) return DownloadGateDecision.WAIT_UNMETERED
        val limit = (if (isMetered) maxCellular else maxWifi).coerceIn(1, 4)
        return if (activeCount < limit) DownloadGateDecision.ALLOW else DownloadGateDecision.WAIT_SLOT
    }
}

/**
 * Thread-safe token bucket shared across active download transfers to enforce
 * an aggregate KB/s speed cap with zero overhead when unlimited (<= 0).
 */
class TokenBucketRateLimiter(
    private val bytesPerSecondProvider: () -> Long,
    private val clockNanos: () -> Long = System::nanoTime,
    private val sleeper: (Long) -> Unit = Thread::sleep
) {
    private val lock = Any()
    private var availableTokens: Double = 0.0
    private var lastRefillNanos: Long = clockNanos()
    private var lastRate: Long = 0L

    fun acquire(bytes: Int, active: () -> Boolean) {
        if (bytes <= 0) return
        while (true) {
            val rate = bytesPerSecondProvider()
            if (rate <= 0L) {
                synchronized(lock) { lastRate = 0L }
                return
            }
            if (!active()) throw TransferStopped()
            val sleepMs = synchronized(lock) {
                val now = clockNanos()
                val capacity = rate.toDouble().coerceAtLeast(64.0 * 1024.0)
                if (lastRate != rate) {
                    lastRate = rate
                    availableTokens = capacity
                    lastRefillNanos = now
                } else {
                    val elapsedSec = ((now - lastRefillNanos).coerceAtLeast(0L)) / 1_000_000_000.0
                    availableTokens = (availableTokens + elapsedSec * rate.toDouble()).coerceAtMost(capacity)
                    lastRefillNanos = now
                }
                if (availableTokens >= bytes.toDouble()) {
                    availableTokens -= bytes.toDouble()
                    0L
                } else {
                    val deficit = bytes.toDouble() - availableTokens
                    // Reserve deficit upfront so concurrent threads share bandwidth evenly.
                    availableTokens -= bytes.toDouble()
                    ceil((deficit / rate.toDouble()) * 1000.0).toLong().coerceIn(1L, 5000L)
                }
            }
            if (sleepMs <= 0L) return
            var remaining = sleepMs
            while (remaining > 0L) {
                if (!active()) throw TransferStopped()
                if (bytesPerSecondProvider() <= 0L) {
                    synchronized(lock) { lastRate = 0L }
                    return
                }
                val chunk = remaining.coerceAtMost(100L)
                try {
                    sleeper(chunk)
                } catch (_: InterruptedException) {
                    throw TransferStopped()
                }
                remaining -= chunk
            }
            return
        }
    }
}
