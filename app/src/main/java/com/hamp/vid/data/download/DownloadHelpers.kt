package com.hamp.vid.data.download

import java.io.File

internal class InlineRetryBudget(private val maxWaitMs: Long = 30000, private val maxRetries: Int = 2) {
    private var spentMs = 0L
    private var retries = 0

    fun take(delayMs: Long): Boolean {
        val delay = delayMs.coerceAtLeast(0)
        if (retries >= maxRetries || delay > maxWaitMs - spentMs) return false
        spentMs += delay
        retries++
        return true
    }
}

internal object PublicationRecovery {
    enum class Result { MISSING, STALE, COMPLETED, FAILED }

    fun eligible(status: String, outputSize: Long): Boolean = outputSize > 0 &&
        status in setOf("publishing", "queued", "waiting-network", "retrying", "downloading", "processing")

    fun recover(
        file: File,
        expectedSize: Long,
        owns: () -> Boolean,
        validate: (File) -> Unit,
        complete: () -> Unit,
        fail: () -> Unit
    ): Result {
        if (!owns()) return Result.STALE
        if (!file.exists()) return Result.MISSING
        val valid = try {
            require(file.isFile && expectedSize > 0 && file.length() == expectedSize)
            validate(file)
            true
        } catch (_: Exception) {
            false
        }
        if (!owns()) return Result.STALE
        return if (valid) {
            complete()
            Result.COMPLETED
        } else {
            fail()
            Result.FAILED
        }
    }
}
