package com.hamp.vid.data.innertube

import java.security.MessageDigest

/**
 * Stateful failover guards for transient YouTube bot-gating.
 * Thresholds mirror the verified 7.70.1 compatibility baseline in
 * docs/YOUTUBE_CLIENT_PROFILES_AND_POTOKEN_SPEC.md and analysis/.
 */

/** Access-ordered cache of the last successful client diagnostic name per video key. */
class ClientSelectionCache(
    private val maxEntries: Int = 16,
    initial: String? = null,
    private val onPersist: ((String) -> Unit)? = null,
) {
    private val entries = object : LinkedHashMap<String, String>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > maxEntries
    }

    init {
        if (!initial.isNullOrBlank()) {
            initial.split("|").filter { it.isNotBlank() }.takeLast(maxEntries).forEach { entries[it] = it }
        }
    }

    @Synchronized fun remember(key: String, clientName: String) {
        entries[key] = clientName
        onPersist?.invoke(serialize())
    }

    @Synchronized fun remembered(key: String): String? = entries[key]

    /** Moves remembered winner(s) to the front while keeping the remaining base order intact. */
    @Synchronized fun ordered(key: String, base: List<InnerTubeClientConfig>): List<InnerTubeClientConfig> {
        val winner = entries[key] ?: return base
        val head = base.filter { it.diagnosticName == winner }
        return head + base.filter { it.diagnosticName != winner }
    }

    @Synchronized fun serialize(): String = entries.values.joinToString("|")
}

/** Persisted cooldown after repeated token-mint failures (3 -> 5m/30m/2h/6h). */
class TokenMintBreaker(
    private val failCountToTrip: Int = 3,
    private val backoffMs: LongArray = longArrayOf(5 * 60_000L, 30 * 60_000L, 2 * 60 * 60_000L, 6 * 60 * 60_000L),
    initial: String? = null,
    private val onPersist: ((String) -> Unit)? = null,
) {
    var failures: Int = 0
        private set
    var tripCount: Int = 0
        private set
    var blockedUntilMs: Long = 0L
        private set

    init {
        val p = initial?.split("|")
        if (p != null && p.size == 3) {
            failures = p[0].toIntOrNull() ?: 0
            tripCount = p[1].toIntOrNull() ?: 0
            blockedUntilMs = p[2].toLongOrNull() ?: 0L
        }
    }

    fun canMint(nowMs: Long): Boolean {
        if (blockedUntilMs <= 0L) return true
        if (nowMs >= blockedUntilMs) {
            blockedUntilMs = 0L
            failures = 0
            onPersist?.invoke(serialize())
            return true
        }
        return false
    }

    fun recordFailure(nowMs: Long) {
        if (!canMint(nowMs)) return
        failures++
        if (failures >= failCountToTrip) {
            blockedUntilMs = nowMs + backoffMs[tripCount.coerceAtMost(backoffMs.lastIndex)]
            tripCount++
            failures = 0
        }
        onPersist?.invoke(serialize())
    }

    fun recordSuccess() {
        if (failures == 0 && tripCount == 0 && blockedUntilMs == 0L) return
        failures = 0
        tripCount = 0
        blockedUntilMs = 0L
        onPersist?.invoke(serialize())
    }

    fun serialize(): String = "$failures|$tripCount|$blockedUntilMs"
}

/** Sliding-window failure guard for player-script/STS extraction (5 failures / 5 min). */
class DecipherFailureGuard(
    private val maxFailures: Int = 5,
    private val windowMs: Long = 5 * 60_000L,
    private val blockAfterTripMs: Long = 30 * 60_000L,
) {
    private val failureTimes = ArrayDeque<Long>()
    private var blockedUntilMs = 0L

    @Synchronized fun isBlocked(nowMs: Long): Boolean {
        if (blockedUntilMs > nowMs) return true
        if (blockedUntilMs > 0L) {
            blockedUntilMs = 0L
            failureTimes.clear()
            return false
        }
        while (failureTimes.isNotEmpty() && nowMs - failureTimes.first() >= windowMs) failureTimes.removeFirst()
        return failureTimes.size >= maxFailures
    }

    @Synchronized fun recordFailure(nowMs: Long) {
        failureTimes.addLast(nowMs)
        while (failureTimes.isNotEmpty() && nowMs - failureTimes.first() >= windowMs) failureTimes.removeFirst()
        if (failureTimes.size >= maxFailures) {
            blockedUntilMs = nowMs + blockAfterTripMs
            failureTimes.clear()
        }
    }

    @Synchronized fun clear() {
        failureTimes.clear()
        blockedUntilMs = 0L
    }
}

/** Web-client SAPISIDHASH formatter (space-delimited SHA-1, seconds). */
object WebRequestSigner {
    fun hash(timestampSec: Long, sapisid: String, origin: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest("$timestampSec $sapisid $origin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun authorization(timestampSec: Long, sapisid: String, origin: String): String =
        "SAPISIDHASH ${timestampSec}_${hash(timestampSec, sapisid, origin)}"
}
