package com.example.engine

import kotlinx.coroutines.delay

/**
 * Thread-safe global token-bucket bandwidth limiter shared across all active download threads
 * and tasks. Set [bytesPerSecLimit] to 0L for unlimited speed.
 */
class BandwidthLimiter(@Volatile var bytesPerSecLimit: Long = 0L) {

    private val lock = Any()
    private var nextAvailableTimeNs: Long = 0L

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0) return
        val limit = bytesPerSecLimit
        if (limit <= 0L) return

        val waitNs = synchronized(lock) {
            val now = System.nanoTime()
            val durationNs = ((bytes.toDouble() / limit.toDouble()) * 1_000_000_000.0).toLong()
            val scheduledStart = if (now > nextAvailableTimeNs) now else nextAvailableTimeNs
            // Allow up to 250ms burst debt so parallel threads stay smooth without jitter
            val maxAheadNs = 2_000_000_000L
            nextAvailableTimeNs = (scheduledStart + durationNs).coerceAtMost(now + maxAheadNs)
            (scheduledStart - now).coerceAtLeast(0L)
        }
        if (waitNs > 1_000_000L) {
            delay(waitNs / 1_000_000L)
        }
    }
}
